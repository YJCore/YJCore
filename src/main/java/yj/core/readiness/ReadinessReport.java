package yj.core.readiness;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ReadinessReport {
    public enum Status {
        OK,
        WARN,
        FAIL
    }

    public static final class Item {
        private final String id;
        private final Status status;
        private final String message;

        public Item(String id, Status status, String message) {
            this.id = id;
            this.status = status;
            this.message = message;
        }

        public String getId() { return id; }
        public Status getStatus() { return status; }
        public String getMessage() { return message; }
    }

    private final List<Item> items = new ArrayList<Item>();

    public void add(String id, Status status, String message) {
        items.add(new Item(id, status, message));
    }

    public List<Item> getItems() {
        return Collections.unmodifiableList(items);
    }

    public int count(Status status) {
        int out = 0;
        for (Item item : items) {
            if (item.getStatus() == status) out++;
        }
        return out;
    }

    public boolean hasFailures() {
        return count(Status.FAIL) > 0;
    }
}
