package net.onelitefeather.blackhole.backend.live;

import java.util.function.Consumer;

/**
 * The broker side of the live signals: opaque bytes on one subject that every replica listens to. {@link NatsLiveBus} is the
 * production adapter; tests use a fake. Both methods throw when the broker is not reachable, and the caller decides what that means.
 */
public interface LiveBus {

    /** Sends the bytes to every replica, this one included. */
    void publish(byte[] body);

    /** Starts delivering every message's bytes to the handler. Retried by the caller while the broker is not reachable. */
    void subscribe(Consumer<byte[]> handler);
}
