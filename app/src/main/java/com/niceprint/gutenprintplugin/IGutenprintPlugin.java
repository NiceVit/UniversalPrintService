/*
 * This file is auto-generated.  DO NOT MODIFY.
 */
package com.niceprint.gutenprintplugin;
public interface IGutenprintPlugin extends android.os.IInterface
{
  /** Default implementation for IGutenprintPlugin. */
  public static class Default implements com.niceprint.gutenprintplugin.IGutenprintPlugin
  {
    /** Version of this AIDL contract (currently 1). */
    @Override public int getApiVersion() throws android.os.RemoteException
    {
      return 0;
    }
    /** Version string of the bundled libgutenprint. */
    @Override public java.lang.String getGutenprintVersion() throws android.os.RemoteException
    {
      return null;
    }
    /** One entry per printer model: "driver\u001Fdisplay name\u001Ffamily". */
    @Override public java.lang.String[] listPrinters() throws android.os.RemoteException
    {
      return null;
    }
    /**
         * Options supported by a driver, given the options chosen so far (they
         * change the choices of dependent options, e.g. Resolution depends on
         * MediaType). One entry per option:
         * "name\u001Ftext\u001Ftype\u001Fdefault\u001Fvalue=text\u001Evalue=text...".
         * type is string | bool | int | double | dimension. Null if unknown driver.
         */
    @Override public java.lang.String[] describeOptions(java.lang.String driver, android.os.Bundle options) throws android.os.RemoteException
    {
      return null;
    }
    /** {pageW, pageH, left, right, bottom, top} in points (1/72 in), or null. */
    @Override public double[] getPageGeometry(java.lang.String driver, android.os.Bundle options) throws android.os.RemoteException
    {
      return null;
    }
    /**
         * Queues a job. Returns immediately; the result arrives through cb.
         * The plugin takes ownership of the descriptors in the request and closes
         * them. Returns false if the request was rejected outright.
         */
    @Override public boolean print(com.niceprint.gutenprintplugin.PrintRequest request, com.niceprint.gutenprintplugin.IPrintCallback cb) throws android.os.RemoteException
    {
      return false;
    }
    /** Cancels a queued or running job. */
    @Override public void cancel(java.lang.String jobId) throws android.os.RemoteException
    {
    }
    @Override
    public android.os.IBinder asBinder() {
      return null;
    }
  }
  /** Local-side IPC implementation stub class. */
  public static abstract class Stub extends android.os.Binder implements com.niceprint.gutenprintplugin.IGutenprintPlugin
  {
    private static final java.lang.String DESCRIPTOR = "com.niceprint.gutenprintplugin.IGutenprintPlugin";
    /** Construct the stub at attach it to the interface. */
    public Stub()
    {
      this.attachInterface(this, DESCRIPTOR);
    }
    /**
     * Cast an IBinder object into an com.niceprint.gutenprintplugin.IGutenprintPlugin interface,
     * generating a proxy if needed.
     */
    public static com.niceprint.gutenprintplugin.IGutenprintPlugin asInterface(android.os.IBinder obj)
    {
      if ((obj==null)) {
        return null;
      }
      android.os.IInterface iin = obj.queryLocalInterface(DESCRIPTOR);
      if (((iin!=null)&&(iin instanceof com.niceprint.gutenprintplugin.IGutenprintPlugin))) {
        return ((com.niceprint.gutenprintplugin.IGutenprintPlugin)iin);
      }
      return new com.niceprint.gutenprintplugin.IGutenprintPlugin.Stub.Proxy(obj);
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
        case TRANSACTION_getApiVersion:
        {
          data.enforceInterface(descriptor);
          int _result = this.getApiVersion();
          reply.writeNoException();
          reply.writeInt(_result);
          return true;
        }
        case TRANSACTION_getGutenprintVersion:
        {
          data.enforceInterface(descriptor);
          java.lang.String _result = this.getGutenprintVersion();
          reply.writeNoException();
          reply.writeString(_result);
          return true;
        }
        case TRANSACTION_listPrinters:
        {
          data.enforceInterface(descriptor);
          java.lang.String[] _result = this.listPrinters();
          reply.writeNoException();
          reply.writeStringArray(_result);
          return true;
        }
        case TRANSACTION_describeOptions:
        {
          data.enforceInterface(descriptor);
          java.lang.String _arg0;
          _arg0 = data.readString();
          android.os.Bundle _arg1;
          if ((0!=data.readInt())) {
            _arg1 = android.os.Bundle.CREATOR.createFromParcel(data);
          }
          else {
            _arg1 = null;
          }
          java.lang.String[] _result = this.describeOptions(_arg0, _arg1);
          reply.writeNoException();
          reply.writeStringArray(_result);
          return true;
        }
        case TRANSACTION_getPageGeometry:
        {
          data.enforceInterface(descriptor);
          java.lang.String _arg0;
          _arg0 = data.readString();
          android.os.Bundle _arg1;
          if ((0!=data.readInt())) {
            _arg1 = android.os.Bundle.CREATOR.createFromParcel(data);
          }
          else {
            _arg1 = null;
          }
          double[] _result = this.getPageGeometry(_arg0, _arg1);
          reply.writeNoException();
          reply.writeDoubleArray(_result);
          return true;
        }
        case TRANSACTION_print:
        {
          data.enforceInterface(descriptor);
          com.niceprint.gutenprintplugin.PrintRequest _arg0;
          if ((0!=data.readInt())) {
            _arg0 = com.niceprint.gutenprintplugin.PrintRequest.CREATOR.createFromParcel(data);
          }
          else {
            _arg0 = null;
          }
          com.niceprint.gutenprintplugin.IPrintCallback _arg1;
          _arg1 = com.niceprint.gutenprintplugin.IPrintCallback.Stub.asInterface(data.readStrongBinder());
          boolean _result = this.print(_arg0, _arg1);
          reply.writeNoException();
          reply.writeInt(((_result)?(1):(0)));
          return true;
        }
        case TRANSACTION_cancel:
        {
          data.enforceInterface(descriptor);
          java.lang.String _arg0;
          _arg0 = data.readString();
          this.cancel(_arg0);
          reply.writeNoException();
          return true;
        }
        default:
        {
          return super.onTransact(code, data, reply, flags);
        }
      }
    }
    private static class Proxy implements com.niceprint.gutenprintplugin.IGutenprintPlugin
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
      /** Version of this AIDL contract (currently 1). */
      @Override public int getApiVersion() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        int _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_getApiVersion, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().getApiVersion();
          }
          _reply.readException();
          _result = _reply.readInt();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      /** Version string of the bundled libgutenprint. */
      @Override public java.lang.String getGutenprintVersion() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_getGutenprintVersion, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().getGutenprintVersion();
          }
          _reply.readException();
          _result = _reply.readString();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      /** One entry per printer model: "driver\u001Fdisplay name\u001Ffamily". */
      @Override public java.lang.String[] listPrinters() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String[] _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_listPrinters, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().listPrinters();
          }
          _reply.readException();
          _result = _reply.createStringArray();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      /**
           * Options supported by a driver, given the options chosen so far (they
           * change the choices of dependent options, e.g. Resolution depends on
           * MediaType). One entry per option:
           * "name\u001Ftext\u001Ftype\u001Fdefault\u001Fvalue=text\u001Evalue=text...".
           * type is string | bool | int | double | dimension. Null if unknown driver.
           */
      @Override public java.lang.String[] describeOptions(java.lang.String driver, android.os.Bundle options) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String[] _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(driver);
          if ((options!=null)) {
            _data.writeInt(1);
            options.writeToParcel(_data, 0);
          }
          else {
            _data.writeInt(0);
          }
          boolean _status = mRemote.transact(Stub.TRANSACTION_describeOptions, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().describeOptions(driver, options);
          }
          _reply.readException();
          _result = _reply.createStringArray();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      /** {pageW, pageH, left, right, bottom, top} in points (1/72 in), or null. */
      @Override public double[] getPageGeometry(java.lang.String driver, android.os.Bundle options) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        double[] _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(driver);
          if ((options!=null)) {
            _data.writeInt(1);
            options.writeToParcel(_data, 0);
          }
          else {
            _data.writeInt(0);
          }
          boolean _status = mRemote.transact(Stub.TRANSACTION_getPageGeometry, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().getPageGeometry(driver, options);
          }
          _reply.readException();
          _result = _reply.createDoubleArray();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      /**
           * Queues a job. Returns immediately; the result arrives through cb.
           * The plugin takes ownership of the descriptors in the request and closes
           * them. Returns false if the request was rejected outright.
           */
      @Override public boolean print(com.niceprint.gutenprintplugin.PrintRequest request, com.niceprint.gutenprintplugin.IPrintCallback cb) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        boolean _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          if ((request!=null)) {
            _data.writeInt(1);
            request.writeToParcel(_data, 0);
          }
          else {
            _data.writeInt(0);
          }
          _data.writeStrongBinder((((cb!=null))?(cb.asBinder()):(null)));
          boolean _status = mRemote.transact(Stub.TRANSACTION_print, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().print(request, cb);
          }
          _reply.readException();
          _result = (0!=_reply.readInt());
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      /** Cancels a queued or running job. */
      @Override public void cancel(java.lang.String jobId) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(jobId);
          boolean _status = mRemote.transact(Stub.TRANSACTION_cancel, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            getDefaultImpl().cancel(jobId);
            return;
          }
          _reply.readException();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
      }
      public static com.niceprint.gutenprintplugin.IGutenprintPlugin sDefaultImpl;
    }
    static final int TRANSACTION_getApiVersion = (android.os.IBinder.FIRST_CALL_TRANSACTION + 0);
    static final int TRANSACTION_getGutenprintVersion = (android.os.IBinder.FIRST_CALL_TRANSACTION + 1);
    static final int TRANSACTION_listPrinters = (android.os.IBinder.FIRST_CALL_TRANSACTION + 2);
    static final int TRANSACTION_describeOptions = (android.os.IBinder.FIRST_CALL_TRANSACTION + 3);
    static final int TRANSACTION_getPageGeometry = (android.os.IBinder.FIRST_CALL_TRANSACTION + 4);
    static final int TRANSACTION_print = (android.os.IBinder.FIRST_CALL_TRANSACTION + 5);
    static final int TRANSACTION_cancel = (android.os.IBinder.FIRST_CALL_TRANSACTION + 6);
    public static boolean setDefaultImpl(com.niceprint.gutenprintplugin.IGutenprintPlugin impl) {
      if (Stub.Proxy.sDefaultImpl == null && impl != null) {
        Stub.Proxy.sDefaultImpl = impl;
        return true;
      }
      return false;
    }
    public static com.niceprint.gutenprintplugin.IGutenprintPlugin getDefaultImpl() {
      return Stub.Proxy.sDefaultImpl;
    }
  }
  /** Version of this AIDL contract (currently 1). */
  public int getApiVersion() throws android.os.RemoteException;
  /** Version string of the bundled libgutenprint. */
  public java.lang.String getGutenprintVersion() throws android.os.RemoteException;
  /** One entry per printer model: "driver\u001Fdisplay name\u001Ffamily". */
  public java.lang.String[] listPrinters() throws android.os.RemoteException;
  /**
       * Options supported by a driver, given the options chosen so far (they
       * change the choices of dependent options, e.g. Resolution depends on
       * MediaType). One entry per option:
       * "name\u001Ftext\u001Ftype\u001Fdefault\u001Fvalue=text\u001Evalue=text...".
       * type is string | bool | int | double | dimension. Null if unknown driver.
       */
  public java.lang.String[] describeOptions(java.lang.String driver, android.os.Bundle options) throws android.os.RemoteException;
  /** {pageW, pageH, left, right, bottom, top} in points (1/72 in), or null. */
  public double[] getPageGeometry(java.lang.String driver, android.os.Bundle options) throws android.os.RemoteException;
  /**
       * Queues a job. Returns immediately; the result arrives through cb.
       * The plugin takes ownership of the descriptors in the request and closes
       * them. Returns false if the request was rejected outright.
       */
  public boolean print(com.niceprint.gutenprintplugin.PrintRequest request, com.niceprint.gutenprintplugin.IPrintCallback cb) throws android.os.RemoteException;
  /** Cancels a queued or running job. */
  public void cancel(java.lang.String jobId) throws android.os.RemoteException;
}
