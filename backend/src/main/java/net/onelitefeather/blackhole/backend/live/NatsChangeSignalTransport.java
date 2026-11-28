package net.onelitefeather.blackhole.backend.live;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import io.micronaut.context.annotation.Primary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * The transport of a multi-replica deployment (openspec add-appeal-chat, design 9). A signal reaches the listeners of this replica at
 * once, and every other replica over the {@link LiveBus}. The bus is a core NATS subscription: at most once, no replay, so a replica that
 * attaches late misses older signals and the clients' safety poll covers them. This replica never delivers its own bus message a second
 * time, because it already delivered the signal locally. Attaching to the bus is retried on the scheduler while NATS is not reachable, so
 * a missing broker never blocks startup or a write.
 */
@Singleton
@Primary
public class NatsChangeSignalTransport implements ChangeSignalTransport {

    private static final Logger LOGGER = LoggerFactory.getLogger(NatsChangeSignalTransport.class);

    /** How long to wait before attaching to the bus again after a failed attempt. */
    static final Duration ATTACH_RETRY = Duration.ofSeconds(5);

    private final LiveBus bus;
    private final LiveScheduler scheduler;
    private final String origin;
    private final List<Consumer<ChangeSignal>> listeners = new CopyOnWriteArrayList<>();
    private boolean attached;
    private boolean retryPending;

    @Inject
    public NatsChangeSignalTransport(LiveBus bus, LiveScheduler scheduler) {
        this(bus, scheduler, UUID.randomUUID().toString());
    }

    NatsChangeSignalTransport(LiveBus bus, LiveScheduler scheduler, String origin) {
        this.bus = bus;
        this.scheduler = scheduler;
        this.origin = origin;
    }

    /**
     * Delivers the signal here first, then publishes it. A failed publish throws; the listeners here already got the signal.
     *
     * @throws IllegalStateException if the bus is not reachable (the caller counts the failure)
     */
    @Override
    public void publish(ChangeSignal signal) {
        deliver(signal);
        this.bus.publish(ChangeSignalCodec.encode(this.origin, signal));
    }

    @Override
    public void subscribe(Consumer<ChangeSignal> listener) {
        this.listeners.add(listener);
        attach();
    }

    private synchronized void attach() {
        if (this.attached || this.retryPending) {
            return;
        }
        try {
            this.bus.subscribe(this::receive);
            this.attached = true;
        } catch (RuntimeException notReachable) {
            LOGGER.info("The live signals are not attached to the bus yet ({}); retrying in {}", notReachable.getMessage(), ATTACH_RETRY);
            this.retryPending = true;
            this.scheduler.schedule(ATTACH_RETRY, this::retry);
        }
    }

    private synchronized void retry() {
        this.retryPending = false;
        attach();
    }

    /** Handles one message from the bus: another replica's signal is delivered here, our own was delivered already. */
    void receive(byte[] body) {
        Optional<ChangeSignalCodec.Received> received = ChangeSignalCodec.decode(body);
        if (received.isEmpty()) {
            LOGGER.debug("Dropped a live signal that does not parse");
            return;
        }
        if (received.get().origin().equals(this.origin)) {
            return;
        }
        deliver(received.get().signal());
    }

    private void deliver(ChangeSignal signal) {
        for (Consumer<ChangeSignal> listener : this.listeners) {
            try {
                listener.accept(signal);
            } catch (RuntimeException e) {
                LOGGER.warn("A live listener failed on a {} signal; the others still get it", signal.kind(), e);
            }
        }
    }
}
