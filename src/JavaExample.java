import pipeipc.Client;
import pipeipc.Message;
import pipeipc.Server;
import pipeipc.SharedVars;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public final class JavaExample {
    public static final class State extends SharedVars {
        public volatile Double speed;
        public volatile Boolean enabled;
        public volatile String mode;
        public volatile Map<String, Object> status;

        public State(Client client) { super(client); }
    }

    private static void waitUntil(BooleanSupplier test, String description) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (test.getAsBoolean()) return;
            Thread.sleep(10);
        }
        throw new IllegalStateException("Timed out waiting for " + description);
    }

    public static void main(String[] args) throws Exception {
        try (Server server = new Server("pipeipc-example")) {
            server.start();

            try (Client first = new Client("pipeipc-example");
                 Client second = new Client("pipeipc-example")) {
                first.connect();
                second.connect();

                try (State a = new State(first); State b = new State(second)) {
                    a.speed = 4.2;
                    a.enabled = true;
                    a.mode = "running";
                    a.status = new LinkedHashMap<>();
                    a.status.put("owner", "first");
                    a.status.put("ready", true);

                    waitUntil(() -> Objects.equals(b.speed, 4.2)
                            && Boolean.TRUE.equals(b.enabled)
                            && "running".equals(b.mode)
                            && b.status != null
                            && Boolean.TRUE.equals(b.status.get("ready")),
                            "initial shared-variable update");

                    a.status.put("history", new ArrayList<>(List.of("started")));
                    ((List<String>) a.status.get("history")).add("running");
                    a.status.put("labels", new LinkedHashSet<>(List.of("alpha")));
                    ((Set<String>) a.status.get("labels")).add("beta");

                    waitUntil(() -> b.status != null
                            && b.status.get("history") instanceof List
                            && ((List<?>) b.status.get("history")).equals(List.of("started", "running"))
                            && b.status.get("labels") instanceof Set
                            && ((Set<?>) b.status.get("labels")).contains("beta"),
                            "nested map, list, and set mutations");

                    AtomicReference<Object> event = new AtomicReference<>();
                    second.on("example.event", (label, value) ->
                            event.set(Arrays.asList(label, value)));
                    first.send("example.event", Map.of("text", "handled by on()"));
                    first.send("example.recv", Map.of("text", "received by recv()"));

                    waitUntil(() -> event.get() != null, "on() message callback");
                    Message message = second.recv(5000);
                    if (message == null)
                        throw new IllegalStateException("Timed out waiting for recv()");
                    System.out.println("on(): " + event.get());
                    System.out.println("recv(): " + message);

                    a.delete("status");
                    waitUntil(() -> !b.contains("status"), "shared-variable deletion");

                    b.status = new LinkedHashMap<>();
                    b.status.put("owner", "second");
                    b.status.put("items", new ArrayList<>(List.of(1)));
                    ((List<Integer>) b.status.get("items")).addAll(List.of(2, 3));
                    waitUntil(() -> a.status != null
                            && a.status.get("items") instanceof List
                            && ((List<?>) a.status.get("items")).equals(List.of(1, 2, 3)),
                            "reverse-direction shared-variable update");

                    System.out.println("Shared variables: " + a.snapshot());
                    System.out.println("Ready: " + a.is_ready());
                    System.out.println("Revision: " + a.get_revision());
                    System.out.println("Sync error: " + a.last_sync_error());
                }
            }
        }
    }
}
