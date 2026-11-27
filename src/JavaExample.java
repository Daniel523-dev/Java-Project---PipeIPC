import pipeipc.Client;
import pipeipc.Server;
import pipeipc.SharedObject;
import java.util.concurrent.TimeUnit;

public final class JavaExample {
    public static final class State extends SharedObject {
        public volatile double speed;
        public volatile double heading;
        public volatile boolean enabled;
        public volatile String status = "Idle";
        public State(Client client) { super(client); }
    }

    public static void main(String[] args) throws Exception {
        try (Server server = new Server("field-example")) {
            server.start();
            try (Client a = new Client("field-example"); Client b = new Client("field-example")) {
                a.connect();
                b.connect();
                try (State first = new State(a); State second = new State(b)) {
                    first.start();
                    second.start();
                    first.speed = 4.5;
                    first.heading = 90.0;
                    first.enabled = true;
                    first.status = "Moving";
                    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    while (System.nanoTime() < end &&
                        (second.speed != 4.5 || second.heading != 90.0 ||
                         !second.enabled || !"Moving".equals(second.status))) Thread.sleep(5);
                    System.out.println(second.speed + " " + second.heading + " " +
                        second.enabled + " " + second.status);
                }
            }
        }
    }
}