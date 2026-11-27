package pipeipc;

import java.util.Map;

/** Native key/value transport used internally by SharedVars. */
final class SharedVarsBackend implements AutoCloseable {
    static { System.loadLibrary("pipeipc_jni"); }
    private long handle;

    SharedVarsBackend(Client client) {
        if (client == null) throw new NullPointerException("client");
        handle = nativeCreate(client.nativeHandle());
        if (handle == 0) throw new IllegalStateException("Could not create shared variables");
    }

    synchronized void set(String key, Object value) { ensureOpen(); nativeWrite(handle, key, value); }
    synchronized Object get(String key) { ensureOpen(); return nativeRead(handle, key); }
    synchronized void delete(String key) { ensureOpen(); nativeDelete(handle, key); }
    synchronized boolean contains(String key) { ensureOpen(); return nativeContains(handle, key); }
    @SuppressWarnings("unchecked")
    synchronized Map<String,Object> snapshot() { ensureOpen(); return (Map<String,Object>)nativeSnapshot(handle); }
    synchronized boolean isReady() { ensureOpen(); return nativeReady(handle); }
    synchronized long getRevision() { ensureOpen(); return nativeRevision(handle); }

    private void ensureOpen() {
        if (handle == 0) throw new IllegalStateException("SharedVars backend is closed");
    }

    @Override public synchronized void close() {
        if (handle != 0) { nativeClose(handle); handle = 0; }
    }

    private static native long nativeCreate(long clientHandle);
    private static native void nativeWrite(long handle, String key, Object value);
    private static native Object nativeRead(long handle, String key);
    private static native void nativeDelete(long handle, String key);
    private static native boolean nativeContains(long handle, String key);
    private static native Object nativeSnapshot(long handle);
    private static native boolean nativeReady(long handle);
    private static native long nativeRevision(long handle);
    private static native void nativeClose(long handle);
}
