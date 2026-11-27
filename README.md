# PipeIPC

PipeIPC provides C++ named-pipe transport with Java/JNI and Python bindings. The original \`Java-Project---PipeIPC\` repository is used as the reference; this repository contains the Java refactor and retains the Python API.

## Python API

The original Python interface is preserved:

\`\`\`python
from pipeipc import Client, Server, SharedVars

server = Server("my-pipe")
server.start()

client = Client("my-pipe")
client.connect()

vars = SharedVars(client)  # starts a 10 ms change-detection thread
vars.test = True           # detected and broadcast automatically

print(vars.test)
vars.close()
client.disconnect()
server.stop()
\`\`\`

\`SharedVars\` watches attributes automatically. Direct assignments, deletions, and in-place nested dictionary/list/set changes are detected by deep comparison. Remote updates are merged into the local object; a local modification wins when the same key changes locally and remotely during the same synchronization pass.

The Python helpers are \`get(key, default=None)\`, \`contains(key)\`, \`snapshot()\`, \`is_ready()\`, \`get_revision()\`, \`last_sync_error()\`, and \`close()\`. The polling interval defaults to 10 ms and can be changed with \`SharedVars(client, poll_interval=0.01)\`.

Supported values are \`None\`, booleans, integers, floats, strings, bytes, lists, tuples, sets/frozensets, and dictionaries with string keys. Nested values must also be supported types.

Run \`python python_example.py\` after building to test messaging, direct attribute updates, nested mutations, and deletion.

## Java API

Java cannot create arbitrary instance fields at runtime. Declare shared fields in a subclass of \`SharedVars\` and access those fields directly. The watcher starts automatically:

\`\`\`java
public final class RobotState extends SharedVars {
    public volatile Double speed;
    public volatile Boolean enabled;

    public RobotState(Client client) {
        super(client);
    }
}

try (RobotState state = new RobotState(client)) {
    state.speed = 4.2;
    state.enabled = true;
}
\`\`\`

The Java API also provides \`get(key)\`, \`get(key, fallback)\`, \`contains(key)\`, \`snapshot()\`, \`is_ready()\`, \`get_revision()\`, \`last_sync_error()\`, \`delete(key)\`, and \`close()\`.

Use wrapper fields (\`Double\`, \`Boolean\`, etc.) where possible. A null reference field allows the watcher to distinguish an unset field from a deliberate \`0\` or \`false\` value. Public mutable fields are preferred; use \`volatile\` for fields accessed across threads.

Supported Java values include booleans, numeric wrappers, strings, byte arrays, maps, lists, and sets. Map keys must be strings.

## Build

The transport is currently Windows named-pipe based. Run \`build.bat\` from an MSVC developer environment with a JDK installed. The script builds the shared native transport and Java/JNI binding. When Python is installed, it also installs pybind11 if needed, attempts to locate or download matching CPython development files, builds \`_pipeipc.pyd\`, and runs \`python_example.py\`. Python compilation is skipped when the Python runtime or development files are unavailable.

Generated artifacts include \`pipeipc_jni.dll\`, \`pipeipc.jar\`, and, when Python builds successfully, \`_pipeipc.pyd\`. Keep \`pipeipc.py\` beside \`_pipeipc.pyd\` when using the Python API.
