// JNI wrapper around libgutenprint.
// Pipeline: Kotlin renders a PDF page to an ARGB_8888 bitmap -> this file feeds it row by row to
// stp_print() -> Gutenprint writes the printer's native stream (ESC/P2, PCL, Canon, ...) to a spool file.
//
// If printed output is shifted by the printer's margins, flip GP_ORIGIN_IS_IMAGEABLE_AREA below.

#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <gutenprint/gutenprint.h>

#include <algorithm>
#include <atomic>
#include <set>
#include <unistd.h>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <utility>
#include <vector>

// 1: stp_set_left/top are measured from the imageable area's corner (assumed Gutenprint behaviour).
// 0: they are measured from the paper edge, so the margins are added.
#ifndef GP_ORIGIN_IS_IMAGEABLE_AREA
#define GP_ORIGIN_IS_IMAGEABLE_AREA 1
#endif

#define TAG "GutenprintJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

std::mutex g_lock;  // Gutenprint keeps global state; serialise all calls.
std::mutex g_reg;   // guards g_live; never held together with g_lock for long, so cancel() works while a page is printing
bool g_inited = false;
std::set<void*> g_live;  // jobs that exist right now (a cancel for a job that is already gone is ignored)

struct Job {
    std::atomic<bool> cancelled{false};  // set from another thread: the rest of the page is printed blank and the page ends properly
    stp_vars_t* vars = nullptr;
    FILE* out = nullptr;
    bool started = false;
    int pages = 0;  // pages printed so far (Gutenprint "PageNumber", needed for duplex back sides)
    float pageW = 0, pageH = 0, left = 0, right = 0, bottom = 0, top = 0;  // points
};

struct JStr {
    JNIEnv* env;
    jstring s;
    const char* c;
    JStr(JNIEnv* e, jstring str) : env(e), s(str), c(str ? e->GetStringUTFChars(str, nullptr) : "") {}
    ~JStr() { if (s && c) env->ReleaseStringUTFChars(s, c); }
    const char* get() const { return c; }
    JStr(const JStr&) = delete;
    JStr& operator=(const JStr&) = delete;
};

void out_cb(void* data, const char* buf, size_t len) { std::fwrite(buf, 1, len, static_cast<FILE*>(data)); }
void err_cb(void*, const char* buf, size_t len) { LOGW("%.*s", static_cast<int>(len), buf); }

std::string ascii(const char* s) {
    std::string r = s ? s : "";
    for (auto& ch : r) {
        if (static_cast<unsigned char>(ch) >= 0x80 || ch == '\t' || ch == '\n' || ch == '\r') ch = ' ';
    }
    return r;
}

jobjectArray to_java(JNIEnv* env, const std::vector<std::string>& v) {
    jclass sc = env->FindClass("java/lang/String");
    jobjectArray arr = env->NewObjectArray(static_cast<jsize>(v.size()), sc, nullptr);
    for (size_t i = 0; i < v.size(); ++i) {
        jstring js = env->NewStringUTF(v[i].c_str());
        env->SetObjectArrayElement(arr, static_cast<jsize>(i), js);
        env->DeleteLocalRef(js);
    }
    return arr;
}

std::vector<std::string> from_java(JNIEnv* env, jobjectArray arr) {
    std::vector<std::string> v;
    if (!arr) return v;
    const jsize n = env->GetArrayLength(arr);
    for (jsize i = 0; i < n; ++i) {
        auto js = static_cast<jstring>(env->GetObjectArrayElement(arr, i));
        if (js) {
            const char* c = env->GetStringUTFChars(js, nullptr);
            v.emplace_back(c ? c : "");
            if (c) env->ReleaseStringUTFChars(js, c);
            env->DeleteLocalRef(js);
        } else {
            v.emplace_back();
        }
    }
    return v;
}

stp_vars_t* make_vars(const char* driver) {
    const stp_printer_t* printer = stp_get_printer_by_driver(driver);
    if (!printer) return nullptr;
    stp_vars_t* v = stp_vars_create();
    stp_set_printer_defaults(v, printer);
    return v;
}

// Reads the list of a string parameter (PageSize, Resolution, PrintingMode...).
void describe_strings(const stp_vars_t* v, const char* name,
                      std::vector<std::pair<std::string, std::string>>& items, std::string& deflt) {
    stp_parameter_t desc;
    stp_describe_parameter(v, name, &desc);
    if (desc.p_type == STP_PARAMETER_TYPE_STRING_LIST && desc.bounds.str) {
        const size_t n = stp_string_list_count(desc.bounds.str);
        for (size_t i = 0; i < n; ++i) {
            const stp_param_string_t* p = stp_string_list_param(desc.bounds.str, i);
            if (!p || !p->name) continue;
            items.emplace_back(ascii(p->name), ascii(p->text ? p->text : p->name));
        }
        if (desc.deflt.str) deflt = ascii(desc.deflt.str);
    }
    stp_parameter_description_destroy(&desc);
}

// True if the string parameter [name] currently offers [value] for these vars (the list depends on what is already set,
// e.g. Resolution depends on MediaType).
bool has_string_value(const stp_vars_t* v, const char* name, const char* value) {
    bool found = false;
    stp_parameter_t desc;
    stp_describe_parameter(v, name, &desc);
    if (desc.p_type == STP_PARAMETER_TYPE_STRING_LIST && desc.bounds.str) {
        const size_t n = stp_string_list_count(desc.bounds.str);
        for (size_t i = 0; i < n && !found; ++i) {
            const stp_param_string_t* p = stp_string_list_param(desc.bounds.str, i);
            if (p && p->name && std::strcmp(p->name, value) == 0) found = true;
        }
    }
    stp_parameter_description_destroy(&desc);
    return found;
}

// Applies one generic option (MediaType, InkType, InputSlot, Quality ...) if the driver really has it and accepts the value.
void apply_option(stp_vars_t* v, const std::string& name, const std::string& value) {
    stp_parameter_t desc;
    stp_describe_parameter(v, name.c_str(), &desc);
    const stp_parameter_type_t t = desc.p_type;
    stp_parameter_description_destroy(&desc);
    if (t == STP_PARAMETER_TYPE_STRING_LIST) {
        if (has_string_value(v, name.c_str(), value.c_str())) stp_set_string_parameter(v, name.c_str(), value.c_str());
        else LOGW("option %s: value '%s' is not offered by this driver, ignored", name.c_str(), value.c_str());
    } else if (t == STP_PARAMETER_TYPE_BOOLEAN) {
        stp_set_boolean_parameter(v, name.c_str(), (value == "true" || value == "1") ? 1 : 0);
    } else {
        LOGW("option %s is not supported by this driver, ignored", name.c_str());
    }
}

// ---- stp_image_t implementation backed by an Android bitmap ----

struct PageImage {
    stp_image_t base;
    const uint8_t* pixels = nullptr;
    uint32_t stride = 0;
    int srcH = 0;
    const std::atomic<bool>* cancel = nullptr;  // when set, the remaining rows are white
    bool rotate = false;           // bitmap is rotated 90 deg clockwise to obtain the page
    int cropX = 0, cropY = 0;      // crop rectangle in page space (pixels)
    int w = 1, h = 1;
};

void img_init(stp_image_t*) {}
void img_reset(stp_image_t*) {}
int img_width(stp_image_t* i) { return static_cast<PageImage*>(i->rep)->w; }
int img_height(stp_image_t* i) { return static_cast<PageImage*>(i->rep)->h; }
const char* img_appname(stp_image_t*) { return "Universal Print Service"; }
void img_conclusion(stp_image_t*) {}

stp_image_status_t img_get_row(stp_image_t* image, unsigned char* data, size_t limit, int row) {
    auto* pi = static_cast<PageImage*>(image->rep);
    if (row < 0 || row >= pi->h) return STP_IMAGE_STATUS_ABORT;
    const int maxPx = static_cast<int>(std::min<size_t>(limit / 3, static_cast<size_t>(pi->w)));
    if (!pi->pixels || (pi->cancel && pi->cancel->load(std::memory_order_relaxed))) {
        std::memset(data, 255, static_cast<size_t>(maxPx) * 3);
        return STP_IMAGE_STATUS_OK;
    }
    const int y = pi->cropY + row;
    for (int x = 0; x < maxPx; ++x) {
        const int px = pi->cropX + x;
        const uint8_t* p;
        if (!pi->rotate) {
            p = pi->pixels + static_cast<size_t>(y) * pi->stride + static_cast<size_t>(px) * 4;
        } else {
            // page(col=px,row=y) = src(x=y, y=srcH-1-px)  (90 deg clockwise)
            p = pi->pixels + static_cast<size_t>(pi->srcH - 1 - px) * pi->stride + static_cast<size_t>(y) * 4;
        }
        unsigned r = p[0], g = p[1], b = p[2];
        const unsigned a = p[3];
        if (a != 255) {  // premultiplied alpha over white
            r = std::min(255u, r + 255 - a);
            g = std::min(255u, g + 255 - a);
            b = std::min(255u, b + 255 - a);
        }
        data[x * 3 + 0] = static_cast<unsigned char>(r);
        data[x * 3 + 1] = static_cast<unsigned char>(g);
        data[x * 3 + 2] = static_cast<unsigned char>(b);
    }
    return STP_IMAGE_STATUS_OK;
}

void init_image(PageImage& pi) {
    pi.base.init = img_init;
    pi.base.reset = img_reset;
    pi.base.width = img_width;
    pi.base.height = img_height;
    pi.base.get_row = img_get_row;
    pi.base.get_appname = img_appname;
    pi.base.conclude = img_conclusion;
    pi.base.rep = &pi;
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_dev_universalprint_service_NativeGutenprint_nativeInit(JNIEnv* env, jclass, jstring jpath) {
    std::lock_guard<std::mutex> g(g_lock);
    if (!g_inited) {
        JStr path(env, jpath);
        setenv("STP_DATA_PATH", path.get(), 1);
        stp_init();
        g_inited = true;
    }
    return stp_printer_model_count();
}

JNIEXPORT jobjectArray JNICALL
Java_dev_universalprint_service_NativeGutenprint_nativeListPrinters(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> g(g_lock);
    std::vector<std::string> lines;
    const int n = stp_printer_model_count();
    for (int i = 0; i < n; ++i) {
        const stp_printer_t* p = stp_get_printer_by_index(i);
        if (!p) continue;
        const char* drv = stp_printer_get_driver(p);
        const char* name = stp_printer_get_long_name(p);
        if (!drv || !name) continue;
        lines.push_back(ascii(drv) + "\t" + ascii(name));
    }
    return to_java(env, lines);
}

JNIEXPORT jobjectArray JNICALL
Java_dev_universalprint_service_NativeGutenprint_nativeDescribe(JNIEnv* env, jclass, jstring jdriver) {
    std::lock_guard<std::mutex> g(g_lock);
    std::vector<std::string> lines;
    JStr drv(env, jdriver);
    stp_vars_t* v = make_vars(drv.get());
    if (v) {
        char buf[768];
        std::vector<std::pair<std::string, std::string>> items;
        std::string deflt;

        describe_strings(v, "PageSize", items, deflt);
        for (auto& it : items) {
            stp_vars_t* c = stp_vars_create_copy(v);
            stp_set_string_parameter(c, "PageSize", it.first.c_str());
            stp_dimension_t w = 0, h = 0, l = 0, r = 0, b = 0, t = 0;
            stp_get_media_size(c, &w, &h);
            stp_get_imageable_area(c, &l, &r, &b, &t);
            std::snprintf(buf, sizeof buf, "P\t%s\t%s\t%.2f\t%.2f\t%.2f\t%.2f\t%.2f\t%.2f",
                          it.first.c_str(), it.second.c_str(), static_cast<double>(w), static_cast<double>(h),
                          static_cast<double>(l), static_cast<double>(r), static_cast<double>(b), static_cast<double>(t));
            lines.emplace_back(buf);
            stp_vars_destroy(c);
        }
        if (!deflt.empty()) lines.push_back("DP\t" + deflt);

        items.clear();
        deflt.clear();
        describe_strings(v, "Resolution", items, deflt);
        for (auto& it : items) {
            stp_vars_t* c = stp_vars_create_copy(v);
            stp_set_string_parameter(c, "Resolution", it.first.c_str());
            int x = -1, y = -1;
            stp_describe_resolution(c, &x, &y);
            if (x > 0 && y > 0) {
                std::snprintf(buf, sizeof buf, "R\t%s\t%s\t%d\t%d", it.first.c_str(), it.second.c_str(), x, y);
                lines.emplace_back(buf);
            }
            stp_vars_destroy(c);
        }
        if (!deflt.empty()) lines.push_back("DR\t" + deflt);

        items.clear();
        deflt.clear();
        describe_strings(v, "PrintingMode", items, deflt);
        for (auto& it : items) lines.push_back("M\t" + it.first);

        items.clear();
        deflt.clear();
        describe_strings(v, "Duplex", items, deflt);
        for (auto& it : items) lines.push_back("U\t" + it.first);

        // Other string options the host may pass in PrintRequest.options: "O\tname\tvalue\ttext", default "OD\tname\tvalue".
        for (const char* opt : {"MediaType", "InkType", "InputSlot", "Quality"}) {
            items.clear();
            deflt.clear();
            describe_strings(v, opt, items, deflt);
            for (auto& it : items) lines.push_back(std::string("O\t") + opt + "\t" + it.first + "\t" + it.second);
            if (!deflt.empty()) lines.push_back(std::string("OD\t") + opt + "\t" + deflt);
        }

        // Borderless printing in Gutenprint is the boolean parameter "FullBleed" (not a separate page size).
        {
            stp_parameter_t d;
            stp_describe_parameter(v, "FullBleed", &d);
            if (d.p_type == STP_PARAMETER_TYPE_BOOLEAN && d.is_active) lines.push_back("B\t1");
            stp_parameter_description_destroy(&d);
        }

        stp_vars_destroy(v);
    }
    return to_java(env, lines);
}

JNIEXPORT jlong JNICALL
Java_dev_universalprint_service_NativeGutenprint_nativeBeginJob(JNIEnv* env, jclass, jstring jdriver, jstring jout,
                                                                jstring jpage, jstring jres, jstring jduplex,
                                                                jboolean color, jboolean fullBleed,
                                                                jobjectArray jextras) {
    std::lock_guard<std::mutex> g(g_lock);
    JStr drv(env, jdriver), out(env, jout), page(env, jpage), res(env, jres), duplex(env, jduplex);
    stp_vars_t* v = make_vars(drv.get());
    if (!v) {
        LOGE("unknown driver %s", drv.get());
        return 0;
    }
    // "fd:N" - write straight into descriptor N (a pipe to the host app): the printer is fed while the page is still being
    // processed, so a cancel can finish the page with blank rows and the printer ejects the sheet properly.
    FILE* f = nullptr;
    if (std::strncmp(out.get(), "fd:", 3) == 0) {
        const int fd = dup(std::atoi(out.get() + 3));
        if (fd >= 0) {
            f = fdopen(fd, "wb");
            if (!f) close(fd);
        }
    } else {
        f = std::fopen(out.get(), "wb");
    }
    if (!f) {
        LOGE("cannot open %s", out.get());
        stp_vars_destroy(v);
        return 0;
    }
    stp_set_string_parameter(v, "PageSize", page.get());
    // MediaType and the other options go first: the list of valid resolutions depends on them.
    const std::vector<std::string> extras = from_java(env, jextras);
    for (size_t i = 0; i + 1 < extras.size(); i += 2) apply_option(v, extras[i], extras[i + 1]);
    if (res.get()[0] != '\0') {
        if (has_string_value(v, "Resolution", res.get())) stp_set_string_parameter(v, "Resolution", res.get());
        else LOGW("resolution %s is not valid for the chosen media, driver default is used", res.get());
    }
    stp_set_string_parameter(v, "PrintingMode", color ? "Color" : "BW");
    stp_set_string_parameter(v, "InputImageType", "RGB");
    if (duplex.get()[0] != '\0') stp_set_string_parameter(v, "Duplex", duplex.get());  // DuplexNoTumble / DuplexTumble
    stp_set_string_parameter(v, "JobMode", "Job");
    if (fullBleed) stp_set_boolean_parameter(v, "FullBleed", 1);  // changes the imageable area to the whole sheet
    stp_set_outfunc(v, out_cb);
    stp_set_outdata(v, f);
    stp_set_errfunc(v, err_cb);
    stp_set_errdata(v, nullptr);

    auto* job = new Job();
    job->vars = v;
    job->out = f;
    stp_dimension_t w = 0, h = 0, l = 0, r = 0, b = 0, t = 0;
    stp_get_media_size(v, &w, &h);
    stp_get_imageable_area(v, &l, &r, &b, &t);
    job->pageW = static_cast<float>(w);
    job->pageH = static_cast<float>(h);
    job->left = static_cast<float>(l);
    job->right = static_cast<float>(r);
    job->bottom = static_cast<float>(b);
    job->top = static_cast<float>(t);
    if (job->pageW <= 0 || job->pageH <= 0) {
        LOGE("page size %s has no dimensions", page.get());
        std::fclose(f);
        stp_vars_destroy(v);
        delete job;
        return 0;
    }
    {
        std::lock_guard<std::mutex> r(g_reg);
        g_live.insert(job);
    }
    return reinterpret_cast<jlong>(job);
}

// Cancel from any thread, without g_lock (a page may be printing under it): the rest of the current page goes out blank.
JNIEXPORT void JNICALL
Java_dev_universalprint_service_NativeGutenprint_nativeCancel(JNIEnv*, jclass, jlong handle) {
    std::lock_guard<std::mutex> r(g_reg);
    void* key = reinterpret_cast<void*>(handle);
    if (g_live.count(key)) static_cast<Job*>(key)->cancelled.store(true);
}

JNIEXPORT jfloatArray JNICALL
Java_dev_universalprint_service_NativeGutenprint_nativePageInfo(JNIEnv* env, jclass, jlong handle) {
    auto* job = reinterpret_cast<Job*>(handle);
    jfloatArray arr = env->NewFloatArray(6);
    if (!job) return arr;
    const jfloat vals[6] = {job->pageW, job->pageH, job->left, job->right, job->bottom, job->top};
    env->SetFloatArrayRegion(arr, 0, 6, vals);
    return arr;
}

JNIEXPORT jboolean JNICALL
Java_dev_universalprint_service_NativeGutenprint_nativePrintPage(JNIEnv* env, jclass, jlong handle, jobject bitmap,
                                                                 jboolean rotate) {
    std::lock_guard<std::mutex> g(g_lock);
    auto* job = reinterpret_cast<Job*>(handle);
    if (!job) return JNI_FALSE;

    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        LOGE("bitmap must be ARGB_8888");
        return JNI_FALSE;
    }
    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS || !pixels) return JNI_FALSE;

    // Page size in pixels after the optional rotation.
    const int pageWpx = rotate ? static_cast<int>(info.height) : static_cast<int>(info.width);
    const int pageHpx = rotate ? static_cast<int>(info.width) : static_cast<int>(info.height);
    const double sx = pageWpx / static_cast<double>(job->pageW);
    const double sy = pageHpx / static_cast<double>(job->pageH);
    // Borderless page sizes: the imageable area covers the whole sheet (often with a little overspray),
    // so the full page bitmap is stretched over it, exactly like CUPS does for borderless media.
    const bool borderless = job->left <= 0.5f && job->top <= 0.5f &&
                            job->right >= job->pageW - 0.5f && job->bottom >= job->pageH - 0.5f;
    const int x0 = borderless ? 0 : std::max(0, static_cast<int>(std::lround(job->left * sx)));
    const int x1 = borderless ? pageWpx : std::min(pageWpx, static_cast<int>(std::lround(job->right * sx)));
    const int y0 = borderless ? 0 : std::max(0, static_cast<int>(std::lround(job->top * sy)));
    const int y1 = borderless ? pageHpx : std::min(pageHpx, static_cast<int>(std::lround(job->bottom * sy)));

    bool ok = false;
    if (x1 > x0 && y1 > y0) {
        PageImage pi;
        init_image(pi);
        pi.cancel = &job->cancelled;
        pi.pixels = static_cast<const uint8_t*>(pixels);
        pi.stride = info.stride;
        pi.srcH = static_cast<int>(info.height);
        pi.rotate = rotate;
        pi.cropX = x0;
        pi.cropY = y0;
        pi.w = x1 - x0;
        pi.h = y1 - y0;

        // Gutenprint is not consistent about what left/top are measured from, so both conventions are tried:
        // first the configured one, then the other (a verification error such as "Left margin must not be less
        // than ..." makes the first attempt fail before anything is written for this page).
        for (int attempt = 0; attempt < 2 && !ok; ++attempt) {
            const bool fromImageable = (GP_ORIGIN_IS_IMAGEABLE_AREA != 0) == (attempt == 0);
            stp_vars_t* pv = stp_vars_create_copy(job->vars);
            stp_set_page_width(pv, job->pageW);
            stp_set_page_height(pv, job->pageH);
            if (fromImageable) {
                stp_set_left(pv, 0);
                stp_set_top(pv, 0);
            } else {
                stp_set_left(pv, job->left);
                stp_set_top(pv, job->top);
            }
            stp_set_width(pv, job->right - job->left);
            stp_set_height(pv, job->bottom - job->top);

            bool started = job->started;
            bool good = true;
            if (!started) {
                good = stp_start_job(pv, &pi.base) != 0;
                started = good;
            }
            stp_set_int_parameter(pv, "PageNumber", job->pages);
            if (good) good = stp_print(pv, &pi.base) != 0;
            if (started) job->started = true;
            if (good) {
                job->pages++;
                ok = true;
            } else {
                LOGW("page attempt %d (origin %s) failed", attempt, fromImageable ? "imageable" : "paper");
            }
            stp_vars_destroy(pv);
        }
    } else {
        LOGE("empty printable area");
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_dev_universalprint_service_NativeGutenprint_nativeEndJob(JNIEnv*, jclass, jlong handle) {
    std::lock_guard<std::mutex> g(g_lock);
    auto* job = reinterpret_cast<Job*>(handle);
    if (!job) return JNI_FALSE;
    bool ok = true;
    if (job->started) {
        PageImage dummy;
        init_image(dummy);
        ok = stp_end_job(job->vars, &dummy.base) != 0;
    }
    std::fflush(job->out);
    if (std::fclose(job->out) != 0) ok = false;
    stp_vars_destroy(job->vars);
    {
        std::lock_guard<std::mutex> r(g_reg);
        g_live.erase(job);
    }
    delete job;
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_dev_universalprint_service_NativeGutenprint_nativeAbortJob(JNIEnv*, jclass, jlong handle) {
    std::lock_guard<std::mutex> g(g_lock);
    auto* job = reinterpret_cast<Job*>(handle);
    if (!job) return;
    if (job->out) std::fclose(job->out);
    if (job->vars) stp_vars_destroy(job->vars);
    {
        std::lock_guard<std::mutex> r(g_reg);
        g_live.erase(job);
    }
    delete job;
}

}  // extern "C"
