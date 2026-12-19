/*
 * This file is auto-generated.  DO NOT MODIFY.
 */
package com.niceprint.gutenprintplugin;
/** Results of a print job, delivered on a binder thread of the client. */
public interface IPrintCallback extends android.os.IInterface
{
  /** Default implementation for IPrintCallback. */
  public static class Default implements com.niceprint.gutenprintplugin.IPrintCallback
  {
    /** Page {@code page} (1-based) of {@code total} was handed to Gutenprint. */
    @Override public void onProgress(java.lang.String jobId, int page, int total) throws android.os.RemoteException
    {
    }
    /** Job complete; all printer data has been written to the output descriptor. */
    @Override public void onFinished(java.lang.String jobId, long bytesWritten, int pages) throws android.os.RemoteException
    {
    }
    /** Job failed. {@code code} is one of PrintPluginService.ERR_*. */
    @Override public void onError(java.lang.String jobId, int code, java.lang.String message) throws android.os.RemoteException
    {
    }
    @Override
    public android.os.IBinder asBinder() {
      return null;
    }
  }
  /** Local-side IPC implementation stub class. */
  public static abstract class Stub extends android.os.Binder implements com.niceprint.gutenprintplugin.IPrintCallback
  {
    private static final java.lang.String DESCRIPTOR = "com.niceprint.gutenprintplugin.IPrintCallback";
    /** Construct the stub at attach it to the interface. */
    public Stub()
    {
      this.attachInterface(this, DESCRIPTOR);
    }
    /**
     * Cast an IBinder object into an com.niceprint.gutenprintplugin.IPrintCallback interface,
     * generating a proxy if needed.
     */
    public static com.niceprint.gutenprintplugin.IPrintCallback asInterface(android.os.IBinder obj)
    {
      if ((obj==null)) {
        return null;
      }
      android.os.IInterface iin = obj.queryLocalInterface(DESCRIPTOR);
      if (((iin!=null)&&(iin instanceof com.niceprint.gutenprintplugin.IPrintCallback))) {
        return ((com.niceprint.gutenprintplugin.IPrintCallback)iin);
      }
      return new com.niceprint.gutenprintplugin.IPrintCallback.Stub.Proxy(obj);
    }
    @Override public android.os.IBinder asBinder()
    {
      return this;
    }
    @Override public boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws android.os.RemoteException
    {
      java.lang.String descriptor = DESCRIPTOR;
      switch (code)
      {
        case INTERFACE_TRANSACTION:
        {
          reply.writeString(descriptor);
          return true;
        }
        case TRANSACTION_onProgress:
        {
          data.enforceInterface(descriptor);
          java.lang.String _arg0;
          _arg0 = data.readString();
          int _arg1;
          _arg1 = data.readInt();
          int _arg2;
          _arg2 = data.readInt();
          this.onProgress(_arg0, _arg1, _arg2);
          return true;
        }
        case TRANSACTION_onFinished:
        {
          data.enforceInterface(descriptor);
          java.lang.String _arg0;
          _arg0 = data.readString();
          long _arg1;
          _arg1 = data.readLong();
          int _arg2;
          _arg2 = data.readInt();
          this.onFinished(_arg0, _arg1, _arg2);
          return true;
        }
        case TRANSACTION_onError:
        {
          data.enforceInterface(descriptor);
          java.lang.String _arg0;
          _arg0 = data.readString();
          int _arg1;
          _arg1 = data.readInt();
          java.lang.String _arg2;
          _arg2 = data.readString();
          this.onError(_arg0, _arg1, _arg2);
          return true;
        }
        default:
        {
          return super.onTransact(code, data, reply, flags);
        }
      }
    }
    private static class Proxy implements com.niceprint.gutenprintplugin.IPrintCallback
    {
      private android.os.IBinder mRemote;
      Proxy(android.os.IBinder remote)
      {
        mRemote = remote;
      }
      @Override public android.os.IBinder asBinder()
      {
        return mRemote;
      }
      public java.lang.String getInterfaceDescriptor()
      {
        return DESCRIPTOR;
      }
      /** Page {@code page} (1-based) of {@code total} was handed to Gutenprint. */
      @Override public void onProgress(java.lang.String jobId, int page, int total) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(jobId);
          _data.writeInt(page);
          _data.writeInt(total);
          boolean _status = mRemote.transact(Stub.TRANSACTION_onProgress, _data, null, android.os.IBinder.FLAG_ONEWAY);
          if (!_status && getDefaultImpl() != null) {
            getDefaultImpl().onProgress(jobId, page, total);
            return;
          }
        }
        finally {
          _data.recycle();
        }
      }
      /** Job complete; all printer data has been written to the output descriptor. */
      @Override public void onFinished(java.lang.String jobId, long bytesWritten, int pages) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(jobId);
          _data.writeLong(bytesWritten);
          _data.writeInt(pages);
          boolean _status = mRemote.transact(Stub.TRANSACTION_onFinished, _data, null, android.os.IBinder.FLAG_ONEWAY);
          if (!_status && getDefaultImpl() != null) {
            getDefaultImpl().onFinished(jobId, bytesWritten, pages);
            return;
          }
        }
        finally {
          _data.recycle();
        }
      }
      /** Job failed. {@code code} is one of PrintPluginService.ERR_*. */
      @Override public void onError(java.lang.String jobId, int code, java.lang.String message) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(jobId);
          _data.writeInt(code);
          _data.writeString(message);
          boolean _status = mRemote.transact(Stub.TRANSACTION_onError, _data, null, android.os.IBinder.FLAG_ONEWAY);
          if (!_status && getDefaultImpl() != null) {
            getDefaultImpl().onError(jobId, code, message);
            return;
          }
        }
        finally {
          _data.recycle();
        }
      }
      public static com.niceprint.gutenprintplugin.IPrintCallback sDefaultImpl;
    }
    static final int TRANSACTION_onProgress = (android.os.IBinder.FIRST_CALL_TRANSACTION + 0);
    static final int TRANSACTION_onFinished = (android.os.IBinder.FIRST_CALL_TRANSACTION + 1);
    static final int TRANSACTION_onError = (android.os.IBinder.FIRST_CALL_TRANSACTION + 2);
    public static boolean setDefaultImpl(com.niceprint.gutenprintplugin.IPrintCallback impl) {
      if (Stub.Proxy.sDefaultImpl == null && impl != null) {
        Stub.Proxy.sDefaultImpl = impl;
        return true;
      }
      return false;
    }
    public static com.niceprint.gutenprintplugin.IPrintCallback getDefaultImpl() {
      return Stub.Proxy.sDefaultImpl;
    }
  }
  /** Page {@code page} (1-based) of {@code total} was handed to Gutenprint. */
  public void onProgress(java.lang.String jobId, int page, int total) throws android.os.RemoteException;
  /** Job complete; all printer data has been written to the output descriptor. */
  public void onFinished(java.lang.String jobId, long bytesWritten, int pages) throws android.os.RemoteException;
  /** Job failed. {@code code} is one of PrintPluginService.ERR_*. */
  public void onError(java.lang.String jobId, int code, java.lang.String message) throws android.os.RemoteException;
}
