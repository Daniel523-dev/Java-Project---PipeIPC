# PipeIPC

A Java binding and direct-field shared-state API built on the PipeIPC native transport. The original `Java-Project---PipeIPC` repository is treated as read-only.

## SharedVars API

The Java API mirrors Python's `pipeipc.SharedVars`: construction starts a background change detector; fields are read and written directly; nested map/list/set/byte-array mutations are detected; updates are broadcast to other clients; and the class exposes `get`, `contains`, `snapshot`, `is_ready`, `get_revision`, `last_sync_error`, and `close`.

Java does not support adding arbitrary instance attributes at runtime. To get Python-like direct field access, declare the shared fields in a subclass:

```java
public final class RobotState extends SharedVars {
    public volatile String mode = "idle";
    public volatile double speed;
    public volatile Map<String,Object> telemetry;

    public RobotState(Client client) {
        super(client); // same as Python's SharedVars(client)
    }

    public RobotState(Client client, double pollIntervalSeconds) {
        super(client, pollIntervalSeconds); // Python's poll_interval
    }
}
```

Then access variables directly. No `set`, `put`, or `get` calls are needed for field access:

```java
RobotState state = new RobotState(client);
state.speed = 4.2;
state.mode = "driving";
state.telemetry = new LinkedHashMap<>();
state.telemetry.put("voltage", 12.4);

System.out.println(state.speed);
System.out.println(state.get("mode")); // Same helper semantics as Python
System.out.println(state.snapshot());
System.out.println(state.is_ready());
System.out.println(state.get_revision());
System.out.println(state.last_sync_error());
state.close();
```

Use public mutable fields, preferably `volatile`. Supported shared field values are booleans, numeric primitives/wrappers, strings, byte arrays, and maps/lists/sets containing PipeIPC-supported values. Map keys must be strings. Declare collection fields using interfaces such as `Map`, `List`, and `Set`.

The default change-detection interval is 0.01 seconds, matching Python. Pass a positive number of seconds to the overloaded constructor to change it. In-place nested mutations are detected by comparing deep snapshots.

### Python/Java differences

Python can add or delete attributes dynamically (`vars.status = ...`, `del vars.status`). Java cannot change an object's field layout at runtime, so direct variables must be declared in the subclass at compile time. Use `delete("status")` to remove a shared key; the declared Java field is reset to its default value. A field initialized to null is treated as not-yet-set at startup; assign a non-null value to publish it. This avoids one client's default null from overwriting another client's first value.

Use try-with-resources for lifecycle management:

```java
try (RobotState state = new RobotState(client)) {
    state.speed = 4.2;
}
```

## Build

The native transport remains Windows named-pipe based. Run `build.bat` from a Visual Studio/MSVC developer environment with a JDK installed. It builds the JNI DLL, Java classes, and JAR, then runs `JavaExample`.
