package pipeipc;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Python pipeipc.SharedVars equivalent for Java.
 * Extend this class and declare public mutable fields for shared variables.
 * The change-detection thread starts automatically.
 */
public class SharedVars implements AutoCloseable {
    private final SharedVarsBackend backend;
    private final Field[] fields;
    private final double pollInterval;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final Object syncLock = new Object();
    private final Map<String,Object> baseline = new LinkedHashMap<>();
    private final Map<String,Object> fieldDefaults = new LinkedHashMap<>();
    private final Set<String> present = new LinkedHashSet<>();
    private volatile Thread watcher;
    private volatile RuntimeException syncError;
    private volatile boolean initialized;
    private volatile boolean closed;
    private volatile long seenRevision;

    public SharedVars(Client client) { this(client, 0.01); }
    public SharedVars(Client client, double pollInterval) {
        if (client == null) throw new NullPointerException("client");
        if (!(pollInterval > 0.0) || Double.isInfinite(pollInterval))
            throw new IllegalArgumentException("pollInterval must be positive");
        this.pollInterval = pollInterval;
        backend = new SharedVarsBackend(client);
        fields = Arrays.stream(getClass().getFields())
            .filter(f -> !Modifier.isStatic(f.getModifiers()))
            .filter(f -> !Modifier.isFinal(f.getModifiers()))
            .filter(f -> !Modifier.isTransient(f.getModifiers()))
            .filter(f -> !f.isSynthetic())
            .toArray(Field[]::new);
        Set<String> names = new HashSet<>();
        try {
            for (Field f : fields) {
                if (!names.add(f.getName()))
                    throw new IllegalArgumentException("Duplicate shared field: " + f.getName());
                validateField(f);
            }
            for (Field f : fields) fieldDefaults.put(f.getName(), copy(f.get(this)));
        } catch (RuntimeException e) {
            backend.close();
            throw e;
        } catch (IllegalAccessException e) {
            backend.close();
            throw new IllegalStateException("Cannot inspect shared fields", e);
        }
        watcher = new Thread(this::watch, "PipeIPC-SharedVars");
        watcher.setDaemon(true);
        watcher.start();
    }

    private static void validateField(Field f) {
        Class<?> t = f.getType();
        if (t == Object.class || t == boolean.class || t == byte.class || t == short.class ||
            t == int.class || t == long.class || t == float.class || t == double.class ||
            t == Boolean.class || t == Byte.class || t == Short.class || t == Integer.class ||
            t == Long.class || t == Float.class || t == Double.class || t == String.class ||
            t == byte[].class || Map.class.isAssignableFrom(t) ||
            List.class.isAssignableFrom(t) || Set.class.isAssignableFrom(t)) return;
        throw new IllegalArgumentException("Unsupported shared field type: " +
            f.getName() + " (" + t.getName() + ")");
    }

    private void watch() {
        while (running.get()) {
            try {
                Thread.sleep(Math.max(1L, (long)(pollInterval * 1000.0)));
                if (!running.get()) break;
                synchronized (syncLock) {
                    if (!closed) synchronizeOnce();
                }
            } catch (InterruptedException e) {
                if (!running.get()) break;
            } catch (Exception e) {
                syncError = e instanceof RuntimeException ? (RuntimeException)e :
                    new IllegalStateException("Shared variable synchronization failed", e);
            }
        }
    }

    private void synchronizeOnce() throws ReflectiveOperationException {
        Map<String,Object> remote = initialized ? Collections.emptyMap() : backend.snapshot();
        if (!initialized) {
            for (Field f : fields) {
                String key = f.getName();
                Object currentValue = copy(f.get(this));
                if (remote.containsKey(key)) {
                    // A non-default subclass initializer or immediate assignment
                    // is treated like a Python attribute assignment after __init__.
                    if (!same(currentValue, fieldDefaults.get(key))) {
                        backend.set(key, currentValue);
                        remote.put(key, copy(currentValue));
                    } else {
                        f.set(this, copy(convert(remote.get(key), f.getType())));
                    }
                } else {
                    Object value = currentValue;
                    // Java reference fields begin as null. Do not publish that
                    // constructor default before application code initializes them.
                    if (value != null || f.getType().isPrimitive()) {
                        backend.set(key, value);
                        remote.put(key, copy(value));
                    }
                }
            }
            baseline.clear();
            baseline.putAll(copyMap(remote));
            for (Field f : fields)
                if (!baseline.containsKey(f.getName()))
                    baseline.put(f.getName(), copy(f.get(this)));
            present.clear();
            present.addAll(remote.keySet());
            seenRevision = backend.getRevision();
            initialized = true;
            syncError = null;
            return;
        }

        Map<String,Object> current = readFields();
        Set<String> dirty = new LinkedHashSet<>();
        for (Field f : fields) {
            String key = f.getName();
            Object value = current.get(key);
            if (!baseline.containsKey(key) || !same(value, baseline.get(key))) dirty.add(key);
        }

        long revision = backend.getRevision();
        if (revision > seenRevision) {
            remote = backend.snapshot();
            Set<String> fieldNames = new HashSet<>();
            for (Field f : fields) fieldNames.add(f.getName());
            for (String key : new ArrayList<>(present))
                if (!fieldNames.contains(key) && !remote.containsKey(key)) {
                    present.remove(key);
                    baseline.remove(key);
                }
            present.addAll(remote.keySet());
            for (Field f : fields) {
                String key = f.getName();
                if (dirty.contains(key)) continue;
                if (remote.containsKey(key)) {
                    Object value = copy(convert(remote.get(key), f.getType()));
                    f.set(this, copy(value));
                    baseline.put(key, copy(value));
                    present.add(key);
                } else if (present.contains(key)) {
                    Object value = defaultValue(f.getType());
                    f.set(this, value);
                    baseline.put(key, copy(value));
                    present.remove(key);
                }
            }
            seenRevision = revision;
        }

        current = readFields();
        for (Field f : fields) {
            String key = f.getName();
            Object value = current.get(key);
            if (!baseline.containsKey(key) || !same(value, baseline.get(key))) {
                backend.set(key, value);
                baseline.put(key, copy(value));
                present.add(key);
            }
        }
        seenRevision = Math.max(seenRevision, backend.getRevision());
        syncError = null;
    }

    private Map<String,Object> readFields() throws IllegalAccessException {
        Map<String,Object> values = new LinkedHashMap<>();
        for (Field f : fields) values.put(f.getName(), copy(f.get(this)));
        return values;
    }

    private static Map<String,Object> copyMap(Map<String,Object> source) {
        Map<String,Object> out = new LinkedHashMap<>();
        source.forEach((k,v) -> out.put(k, copy(v)));
        return out;
    }

    private static Object copy(Object value) {
        if (value instanceof byte[]) return ((byte[])value).clone();
        if (value instanceof Map<?,?>) {
            Map<Object,Object> out = new LinkedHashMap<>();
            ((Map<?,?>)value).forEach((k,v) -> out.put(k, copy(v)));
            return out;
        }
        if (value instanceof List<?>) {
            List<Object> out = new ArrayList<>();
            for (Object v : (List<?>)value) out.add(copy(v));
            return out;
        }
        if (value instanceof Set<?>) {
            Set<Object> out = new LinkedHashSet<>();
            for (Object v : (Set<?>)value) out.add(copy(v));
            return out;
        }
        return value;
    }

    private static boolean same(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null || a.getClass() != b.getClass()) return false;
        if (a instanceof byte[]) return Arrays.equals((byte[])a, (byte[])b);
        if (a instanceof Map<?,?>) {
            Map<?,?> x = (Map<?,?>)a, y = (Map<?,?>)b;
            if (!x.keySet().equals(y.keySet())) return false;
            for (Object key : x.keySet()) if (!same(x.get(key), y.get(key))) return false;
            return true;
        }
        if (a instanceof List<?>) {
            List<?> x = (List<?>)a, y = (List<?>)b;
            if (x.size() != y.size()) return false;
            for (int i = 0; i < x.size(); i++) if (!same(x.get(i), y.get(i))) return false;
            return true;
        }
        if (a instanceof Set<?>) {
            Set<?> x = (Set<?>)a, y = (Set<?>)b;
            if (x.size() != y.size()) return false;
            List<Object> unmatched = new ArrayList<>(y);
            outer: for (Object value : x) {
                for (int i = 0; i < unmatched.size(); i++) {
                    if (same(value, unmatched.get(i))) {
                        unmatched.remove(i);
                        continue outer;
                    }
                }
                return false;
            }
            return unmatched.isEmpty();
        }
        if (a instanceof Double && Double.isNaN((Double)a) && Double.isNaN((Double)b)) return true;
        if (a instanceof Float && Float.isNaN((Float)a) && Float.isNaN((Float)b)) return true;
        return a.equals(b);
    }

    private static Object convert(Object value, Class<?> type) {
        if (value == null) {
            if (type.isPrimitive()) throw new IllegalStateException("Remote null for primitive " + type.getName());
            return null;
        }
        if (type == Object.class || type.isInstance(value)) return value;
        if (value instanceof Number) {
            Number n = (Number)value;
            if (type == byte.class || type == Byte.class) return n.byteValue();
            if (type == short.class || type == Short.class) return n.shortValue();
            if (type == int.class || type == Integer.class) return n.intValue();
            if (type == long.class || type == Long.class) return n.longValue();
            if (type == float.class || type == Float.class) return n.floatValue();
            if (type == double.class || type == Double.class) return n.doubleValue();
        }
        throw new IllegalStateException("Remote value " + value.getClass().getName() +
            " is incompatible with field " + type.getName());
    }

    private static Object defaultValue(Class<?> t) {
        if (!t.isPrimitive()) return null;
        if (t == boolean.class) return false;
        if (t == byte.class) return (byte)0;
        if (t == short.class) return (short)0;
        if (t == int.class) return 0;
        if (t == long.class) return 0L;
        if (t == float.class) return 0F;
        if (t == double.class) return 0D;
        return null;
    }

    /** Python SharedVars.get(key, default=None). */
    public final Object get(String key) { return get(key, null); }
    public final Object get(String key, Object fallback) {
        Objects.requireNonNull(key, "key");
        synchronized (syncLock) {
            for (Field f : fields) {
                if (!f.getName().equals(key)) continue;
                if (!fieldActive(f)) return fallback;
                try { return f.get(this); }
                catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            }
            return backend.contains(key) ? copy(backend.get(key)) : fallback;
        }
    }

    /** Python SharedVars.contains(key) / key in shared_vars. */
    public final boolean contains(String key) {
        Objects.requireNonNull(key, "key");
        synchronized (syncLock) {
            for (Field f : fields) if (f.getName().equals(key) && fieldActive(f)) return true;
            return backend.contains(key);
        }
    }

    private boolean fieldActive(Field f) {
        String key = f.getName();
        if (present.contains(key)) return true;
        try {
            Object value = f.get(this);
            if (!initialized) return value != null || f.getType().isPrimitive();
            return baseline.containsKey(key) && !same(value, baseline.get(key));
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Detached copy of the currently visible shared variables. */
    public final Map<String,Object> snapshot() {
        synchronized (syncLock) {
            Map<String,Object> values = copyMap(backend.snapshot());
            try {
                for (Field f : fields) {
                    String key = f.getName();
                    if (fieldActive(f)) values.put(key, copy(f.get(this)));
                    else values.remove(key);
                }
            } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            return values;
        }
    }

    public final boolean is_ready() { return backend.isReady(); }
    public final long get_revision() { return backend.getRevision(); }
    public final RuntimeException last_sync_error() { return syncError; }
    public final boolean isClosed() { return closed; }

    /** Java has no 'del object.attribute'; this is its explicit equivalent. */
    public final void delete(String key) {
        Objects.requireNonNull(key, "key");
        synchronized (syncLock) {
            ensureOpen();
            if (!initialized) {
                try { synchronizeOnce(); }
                catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            }
            Field target = null;
            for (Field f : fields) if (f.getName().equals(key)) { target = f; break; }
            backend.delete(key);
            present.remove(key);
            if (target != null) {
                try {
                    Object value = defaultValue(target.getType());
                    target.set(this, value);
                    baseline.put(key, copy(value));
                } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            } else baseline.remove(key);
            seenRevision = backend.getRevision();
        }
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("SharedVars is closed");
    }

    @Override public void close() {
        if (closed) return;
        running.set(false);
        Thread t = watcher;
        if (t != null) t.interrupt();
        if (t != null && t != Thread.currentThread()) {
            try { t.join(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        synchronized (syncLock) {
            if (closed) return;
            RuntimeException error = null;
            try { synchronizeOnce(); }
            catch (Exception e) {
                error = e instanceof RuntimeException ? (RuntimeException)e :
                    new IllegalStateException("Final shared-state sync failed", e);
            }
            closed = true;
            backend.close();
            if (error != null) throw error;
        }
    }
}
