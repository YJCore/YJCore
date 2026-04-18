package yj.core.module;

public interface Module {
    String id();
    void enable();
    void disable();
    default void restart() {
        disable();
        enable();
    }
}
