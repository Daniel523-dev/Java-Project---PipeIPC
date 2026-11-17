package pipeipc;
@FunctionalInterface
public interface MessageListener {
    void onMessage(String label, Object value);
}