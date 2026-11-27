# PipeIPC

Java binding with a Python-compatible shared-state API, built on the original PipeIPC native transport. The original `Java-Project---PipeIPC` repository is treated as read-only.

## SharedVars

The API follows Python's `pipeipc.SharedVars` behavior:

- `new SharedVars(client)` starts a background change detector automatically.
- Public fields are read and written directly; no shared-variable `set`, `put`, or `get` calls are needed for normal access.
- Nested map/list/set/byte-array changes are detected by deep comparison.
- Remote updates are applied to local fields. Local changes win when both sides modify the same key during one sync pass.
- The polling interval defaults to 0.01 seconds, as in Python.
- Helpers match the Python API: `get(key)`, `get(key, default)`, `contains(key)`, `snapshot()`, `is_ready()`, `get_revision()`, `last_sync_error()`, and `close()`.
- `Client.connected()` and `Client.id()` mirror Python client properties; `Server.running()` mirrors the Python server property. Java exposes them as methods.

Java cannot add arbitrary instance attributes dynamically. Declare the shared variables as public fields in a subclass:

```java
public final class RobotState extends SharedVars {
    public volatile Double speed;
    public volatile Boolean enabled;
    public volatile String mode;
    public volatile Map<String,Object> telemetry;

    public RobotState(Client client) {
        super(client);
    }

    public RobotState(Client client, double pollIntervalSeconds) {
        super(client, pollIntervalSeconds);
    }
}
```

Use it like the Python object:

```java
RobotState state = new RobotState(client);
state.speed = 4.2;
state.mode = "driving";
state.enabled = true;
state.telemetry = new LinkedHashMap<>();
state.telemetry.put("voltage", 12.4);

System.out.println(state.speed);
System.out.println(state.get("mode"));
System.out.println(state.snapshot());
state.close();
```

Prefer wrapper fields (`Double`, `Boolean`, `Integer`, etc.) over primitives. Wrapper fields begin as null, so an explicit assignment of `0` or `false` before the first polling pass is distinguishable from Java's uninitialized field value. Primitive fields are supported, but an assignment equal to the JVM default (such as `0` or `false`) before the first pass cannot be distinguished from an untouched field.

Supported values are booleans, numeric primitives/wrappers, strings, byte arrays, maps, lists, and sets containing PipeIPC-supported values. Map keys must be strings. Declare collection fields using interfaces such as `Map`, `List`, and `Set`; use public mutable fields, preferably `volatile`.

### Java language differences

Python can create or delete object attributes at runtime (`vars.status = ...`, `del vars.status`). Java cannot alter an object's field layout at runtime, so direct fields must be declared in the subclass at compile time. Use `delete("status")` to remove a shared key; the corresponding Java field is reset to its default value. A reference field that is null at startup is treated as not-yet-set; assign a non-null value to publish it. Non-null field initializers and assignments made before the first poll are treated as local values, so leave fields null when a new client should first adopt existing remote values.

Use try-with-resources for lifecycle management:

```java
try (RobotState state = new RobotState(client)) {
    state.speed = 4.2;
}
```

## Build

The native transport remains Windows named-pipe based. Run `build.bat` from an MSVC developer environment with a JDK installed. It builds the JNI DLL, Java classes, and JAR, then runs `JavaExample`.
