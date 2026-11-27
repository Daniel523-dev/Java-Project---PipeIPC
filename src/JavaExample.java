import pipeipc.Client;
import pipeipc.Server;
import pipeipc.SharedVars;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class JavaExample {
    public static final class State extends SharedVars {
        public volatile Double speed;
        public volatile Boolean enabled;
        public volatile String mode;
        public volatile Map<String,Object> status;
        public State(Client client) { super(client); }
        public State(Client client, double pollIntervalSeconds) { super(client, pollIntervalSeconds); }
    }

    private static void waitUntil(java.util.function.BooleanSupplier test, String what) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < end) {
            if (test.getAsBoolean()) return;
            Thread.sleep(10);
        }
        throw new IllegalStateException("Timed out waiting for " + what);
    }

    public static void main(String[] args) throws Exception {
        try (Server server = new Server("pipeipc-example")) {
            server.start();
            try (Client first = new Client("pipeipc-example");
                 Client second = new Client("pipeipc-example")) {
                first.connect();
                second.connect();
                try (State a = new State(first); State b = new State(second)) {
                    a.speed = 0.0;
                    a.enabled = false;
                    a.mode = "idle";
                    a.status = new LinkedHashMap<>();
                    a.status.put("owner", "first");
                    a.status.put("ready", true);
                    waitUntil(() -> b.speed != null && b.speed == 0.0 &&
                        Boolean.FALSE.equals(b.enabled) && "idle".equals(b.mode) && b.status != null &&
                        Boolean.TRUE.equals(b.status.get("ready")),
                        "initial direct-field update");

                    a.status.put("ready", false);
                    a.status.put("history", new ArrayList<String>());
                    ((List<String>)a.status.get("history")).add("started");
                    a.status.put("labels", new LinkedHashSet<>(List.of("alpha")));
                    ((Set<String>)a.status.get("labels")).add("beta");
                    waitUntil(() -> b.status != null && Boolean.FALSE.equals(b.status.get("ready")) &&
                        b.status.get("history") instanceof List &&
                        ((List<?>)b.status.get("history")).contains("started") &&
                        b.status.get("labels") instanceof Set &&
                        ((Set<?>)b.status.get("labels")).contains("beta"),
                        "nested map, list, and set mutations");

                    a.status.put("items", new ArrayList<>(List.of(1, 2, 3)));
                    waitUntil(() -> b.status != null && b.status.get("items") instanceof List &&
                        ((List<?>)b.status.get("items")).size() == 3,
                        "in-place nested list update");

                    System.out.println("speed=" + b.speed + ", enabled=" + b.enabled);
                    System.out.println("Shared variables: " + a.snapshot());
                    System.out.println("Ready: " + a.is_ready());
                    System.out.println("Revision: " + a.get_revision());
                    System.out.println("Sync error: " + a.last_sync_error());
                }
            }
        }
    }
}
