package pipeipc;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Polls public mutable fields and synchronizes them through PipeIPC. */
public abstract class SharedObject implements AutoCloseable {
    private final SharedVars backend;
    private final Field[] fields;
    private final long interval;
    private final AtomicBoolean running = new AtomicBoolean();
    private final Map<String,Object> seen = new LinkedHashMap<>();
    private volatile Thread watcher;
    private volatile RuntimeException failure;

    protected SharedObject(Client client) { this(client, 5); }
    protected SharedObject(Client client, long intervalMillis) {
        if (client == null) throw new NullPointerException("client");
        if (intervalMillis < 1) throw new IllegalArgumentException("intervalMillis must be positive");
        interval = intervalMillis;
        backend = new SharedVars(client);
        fields = Arrays.stream(getClass().getFields())
            .filter(f -> !Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers())
                && !Modifier.isTransient(f.getModifiers()) && !f.isSynthetic())
            .toArray(Field[]::new);
        if (fields.length == 0) {
            backend.close();
            throw new IllegalArgumentException("Declare at least one public mutable field");
        }
        for (Field f : fields) validate(f);
    }

    private static void validate(Field f) {
        Class<?> t = f.getType();
        if (t.isPrimitive() || t == Boolean.class || t == Byte.class || t == Short.class ||
            t == Integer.class || t == Long.class || t == Float.class || t == Double.class ||
            t == String.class || t == byte[].class || Map.class.isAssignableFrom(t) ||
            List.class.isAssignableFrom(t) || Set.class.isAssignableFrom(t)) return;
        throw new IllegalArgumentException("Unsupported shared field: " + f.getName() + " (" + t.getName() + ")");
    }

    /** Call after the subclass constructor has completed. */
    public final synchronized void start() {
        checkFailure();
        if (running.get()) return;
        Map<String,Object> remote = backend.snapshot();
        try {
            for (Field f : fields) {
                String k = f.getName();
                if (remote.containsKey(k)) {
                    Object v = convert(remote.get(k), f.getType());
                    f.set(this, copy(v));
                    seen.put(k, copy(v));
                } else {
                    Object v = copy(f.get(this));
                    backend.set(k, v);
                    seen.put(k, copy(v));
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot initialize shared fields", e);
        }
        running.set(true);
        watcher = new Thread(this::loop, "PipeIPC-Field-Watcher");
        watcher.setDaemon(true);
        watcher.start();
    }

    private void loop() {
        while (running.get()) {
            try {
                Map<String,Object> remote = backend.snapshot();
                for (Field f : fields) {
                    String k = f.getName();
                    Object local = copy(f.get(this));
                    Object old = seen.get(k);
                    boolean lc = !Objects.deepEquals(local, old);
                    boolean rp = remote.containsKey(k);
                    Object rv = rp ? copy(convert(remote.get(k), f.getType())) : null;
                    boolean rc = rp && !Objects.deepEquals(rv, old);
                    if (lc) {
                        backend.set(k, local);
                        seen.put(k, copy(local));
                    } else if (rc) {
                        f.set(this, copy(rv));
                        seen.put(k, copy(rv));
                    }
                }
                Thread.sleep(interval);
            } catch (InterruptedException e) {
                if (!running.get()) break;
            } catch (Exception e) {
                failure = e instanceof RuntimeException ? (RuntimeException)e :
                    new IllegalStateException("Field synchronization failed", e);
                running.set(false);
            }
        }
    }

    private static Object convert(Object v, Class<?> t) {
        if (v == null) {
            if (t.isPrimitive()) throw new IllegalStateException("Remote null for primitive " + t.getName());
            return null;
        }
        if (v instanceof Number) {
            Number n = (Number)v;
            if (t == byte.class || t == Byte.class) return n.byteValue();
            if (t == short.class || t == Short.class) return n.shortValue();
            if (t == int.class || t == Integer.class) return n.intValue();
            if (t == long.class || t == Long.class) return n.longValue();
            if (t == float.class || t == Float.class) return n.floatValue();
            if (t == double.class || t == Double.class) return n.doubleValue();
        }
        if (!t.isInstance(v)) throw new IllegalStateException("Remote " + v.getClass().getName() +
            " does not match " + t.getName());
        return v;
    }

    private static Object copy(Object v) {
        if (v instanceof byte[]) return ((byte[])v).clone();
        if (v instanceof Map<?,?>) {
            Map<Object,Object> m = new LinkedHashMap<>();
            ((Map<?,?>)v).forEach((k,x) -> m.put(k, copy(x)));
            return m;
        }
        if (v instanceof List<?>) {
            List<Object> a = new ArrayList<>();
            for (Object x : (List<?>)v) a.add(copy(x));
            return a;
        }
        if (v instanceof Set<?>) {
            Set<Object> s = new LinkedHashSet<>();
            for (Object x : (Set<?>)v) s.add(copy(x));
            return s;
        }
        return v;
    }

    private void checkFailure() {
        if (failure != null) throw new IllegalStateException("PipeIPC watcher stopped", failure);
    }
    public final boolean isRunning() { return running.get(); }

    @Override public final synchronized void close() {
        running.set(false);
        Thread t = watcher;
        if (t != null) {
            t.interrupt();
            try { t.join(2000); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        backend.close();
        checkFailure();
    }
}