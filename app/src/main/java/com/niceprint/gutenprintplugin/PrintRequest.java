package com.niceprint.gutenprintplugin;

import android.os.Bundle;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;

/**
 * One print job. The host app opens a read descriptor on the document and a
 * write descriptor on wherever the printer data should go (a pipe, a socket
 * to port 9100, a USB bulk-out wrapper, a file ...).
 */
public final class PrintRequest implements Parcelable {
    public static final int SCALE_FIT = 0;      // keep aspect, whole page visible
    public static final int SCALE_FILL = 1;     // keep aspect, crop overflow
    public static final int SCALE_STRETCH = 2;  // ignore aspect

    /** Unique id chosen by the caller (used for cancel and callbacks). */
    public String jobId;
    /** Gutenprint driver name, e.g. "bjc-PIXMA-G3010" (see listPrinters()). */
    public String driver;
    /** "application/pdf" or "image/*" (png, jpeg, webp ...). */
    public String mimeType;
    /** Document to print, read side. */
    public ParcelFileDescriptor input;
    /** Where the printer-specific byte stream is written. */
    public ParcelFileDescriptor output;
    /** Gutenprint options as strings: PageSize, Resolution, InkType, MediaType, FullBleed ... */
    public Bundle options = new Bundle();
    /** Rendering resolution handed to Gutenprint (72..1200, default 300). */
    public int inputDpi = 300;
    public int scaleMode = SCALE_FIT;
    /** Rotate landscape pages onto portrait paper (and vice versa) if that gives a larger image. */
    public boolean autoRotate = true;
    /** e.g. "1-3,5" (1-based). Null or empty = all pages. */
    public String pageRange;
    public int copies = 1;

    public PrintRequest() {}

    private PrintRequest(Parcel in) {
        jobId = in.readString();
        driver = in.readString();
        mimeType = in.readString();
        input = in.readParcelable(ParcelFileDescriptor.class.getClassLoader());
        output = in.readParcelable(ParcelFileDescriptor.class.getClassLoader());
        Bundle b = in.readBundle(getClass().getClassLoader());
        options = b != null ? b : new Bundle();
        inputDpi = in.readInt();
        scaleMode = in.readInt();
        autoRotate = in.readInt() != 0;
        pageRange = in.readString();
        copies = in.readInt();
    }

    @Override public void writeToParcel(Parcel out, int flags) {
        out.writeString(jobId);
        out.writeString(driver);
        out.writeString(mimeType);
        out.writeParcelable(input, flags);
        out.writeParcelable(output, flags);
        out.writeBundle(options);
        out.writeInt(inputDpi);
        out.writeInt(scaleMode);
        out.writeInt(autoRotate ? 1 : 0);
        out.writeString(pageRange);
        out.writeInt(copies);
    }

    @Override public int describeContents() {
        return CONTENTS_FILE_DESCRIPTOR;
    }

    public static final Creator<PrintRequest> CREATOR = new Creator<PrintRequest>() {
        @Override public PrintRequest createFromParcel(Parcel in) { return new PrintRequest(in); }
        @Override public PrintRequest[] newArray(int n) { return new PrintRequest[n]; }
    };
}
