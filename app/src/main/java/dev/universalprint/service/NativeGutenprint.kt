package dev.universalprint.service

import android.graphics.Bitmap

/** Thin JNI bridge to libgutenprintjni.so (see app/src/main/cpp/gutenprint_jni.cpp). */
object NativeGutenprint {
    init {
        System.loadLibrary("gutenprintjni")
    }

    /** Points Gutenprint at the extracted XML data and initialises it. Returns number of printer models. */
    @JvmStatic external fun nativeInit(dataPath: String): Int

    /** Lines "driver\tLong name". */
    @JvmStatic external fun nativeListPrinters(): Array<String>

    /**
     * Capabilities of one driver, tab separated lines:
     * P name text w h left right bottom top   (page size, points)
     * R name text xdpi ydpi                   (resolution)
     * M Color|BW                              (printing mode)
     * U None|DuplexNoTumble|DuplexTumble      (duplex values the driver supports)
     * B 1                                     (the driver supports the "FullBleed" parameter: borderless)
     * DP name / DR name                       (defaults)
     * O option value text                     (value of a string option: MediaType, InkType, InputSlot, Quality)
     * OD option value                         (default value of that option)
     */
    @JvmStatic external fun nativeDescribe(driver: String): Array<String>

    /** Starts a job writing printer-ready data to [outPath] (a file path, or "fd:N" to write straight into descriptor N). Returns 0 on failure. An empty [resolution] means the driver default. */
    @JvmStatic external fun nativeBeginJob(
        driver: String, outPath: String, pageSize: String, resolution: String, duplex: String, color: Boolean,
        fullBleed: Boolean,
        /** Flat list name, value, name, value ... of further Gutenprint string options (MediaType, InkType, ...). */
        extras: Array<String>
    ): Long

    /** [pageW, pageH, left, right, bottom, top] in points (bottom/top measured from the top edge). */
    @JvmStatic external fun nativePageInfo(handle: Long): FloatArray

    /** [bitmap] must be ARGB_8888 and cover the whole page; if [rotate] it is rotated 90° clockwise. */
    @JvmStatic external fun nativePrintPage(handle: Long, bitmap: Bitmap, rotate: Boolean): Boolean

    /** Callable from any thread while a page is printing: the rest of the page is printed blank and the page ends properly. */
    @JvmStatic external fun nativeCancel(handle: Long)

    @JvmStatic external fun nativeEndJob(handle: Long): Boolean

    @JvmStatic external fun nativeAbortJob(handle: Long)
}
