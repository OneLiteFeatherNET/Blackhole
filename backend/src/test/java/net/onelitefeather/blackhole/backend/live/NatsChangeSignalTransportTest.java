package net.onelitefeather.blackhole.backend.live;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The bus adapter between replicas, over a fake bus that behaves like one core subject: every subscriber gets every message, the sender too. */
class NatsChangeSignalTransportTest {

    private static final ChangeSignal CHANGED = ChangeSignal.changed("PUNISHMENT-1", 7L, LiveAudience.PLAYER);

    @Test
    void aSignalIsDeliveredOnceToTheListenersOfThisReplicaEvenThoughTheBusEchoesIt() {
        FakeLiveBus bus = new FakeLiveBus();
        LiveTestDoubles.ManualScheduler scheduler = new LiveTestDoubles.ManualScheduler();
        NatsChangeSignalTransport replica = new NatsChangeSignalTransport(bus, scheduler, "replica-a");
        List<ChangeSignal> heard = new ArrayList<>();
        replica.subscribe(heard::add);

        replica.publish(CHANGED);

        assertEquals(List.of(CHANGED), heard, "the sender must deliver its own signal exactly once");
    }

    @Test
    void aSignalPublishedOnAnotherReplicaReachesTheListenersHereOnce() {
        FakeLiveBus bus = new FakeLiveBus();
        LiveTestDoubles.ManualScheduler scheduler = new LiveTestDoubles.ManualScheduler();
        NatsChangeSignalTransport sender = new NatsChangeSignalTransport(bus, scheduler, "replica-a");
        NatsChangeSignalTransport receiver = new NatsChangeSignalTransport(bus, scheduler, "replica-b");
        List<ChangeSignal> senderHeard = new ArrayList<>();
        List<ChangeSignal> receiverHeard = new ArrayList<>();
        sender.subscribe(senderHeard::add);
        receiver.subscribe(receiverHeard::add);

        sender.publish(CHANGED);

        assertEquals(List.of(CHANGED), senderHeard, "the sender's own listeners get the signal once");
        assertEquals(List.of(CHANGED), receiverHeard, "the other replica's listeners get the signal once");
    }

    @Test
    void theTransportAttachesOnceForAllListeners() {
        FakeLiveBus bus = new FakeLiveBus();
        NatsChangeSignalTransport replica = new NatsChangeSignalTransport(bus, new LiveTestDoubles.ManualScheduler(), "replica-a");

        replica.subscribe(signal -> { });
        replica.subscribe(signal -> { });

        assertEquals(1, bus.subscriptions(), "two listeners must share one bus subscription, or every signal arrives twice");
    }

    @Test
    void aMissingBusDoesNotFailSubscribeAndTheAttachIsRetriedOnTheScheduler() {
        FakeLiveBus bus = new FakeLiveBus();
        bus.reachable = false;
        LiveTestDoubles.ManualScheduler scheduler = new LiveTestDoubles.ManualScheduler();
        NatsChangeSignalTransport replica = new NatsChangeSignalTransport(bus, scheduler, "replica-a");
        List<ChangeSignal> heard = new ArrayList<>();

        replica.subscribe(heard::add);
        assertEquals(0, bus.subscriptions(), "nothing is attached while the bus is down");
        assertEquals(1, scheduler.pending(), "one retry is scheduled");

        bus.reachable = true;
        scheduler.advance(NatsChangeSignalTransport.ATTACH_RETRY);

        assertEquals(1, bus.subscriptions(), "the retry attaches once the bus is reachable");
    }

    @Test
    void aSignalFromAnotherReplicaArrivingAfterTheAttachIsDelivered() {
        FakeLiveBus bus = new FakeLiveBus();
        bus.reachable = false;
        LiveTestDoubles.ManualScheduler scheduler = new LiveTestDoubles.ManualScheduler();
        NatsChangeSignalTransport replica = new NatsChangeSignalTransport(bus, scheduler, "replica-b");
        List<ChangeSignal> heard = new ArrayList<>();
        replica.subscribe(heard::add);
        bus.reachable = true;
        scheduler.advance(NatsChangeSignalTransport.ATTACH_RETRY);

        bus.deliverFromOtherReplica(ChangeSignalCodec.encode("replica-a", CHANGED));

        assertEquals(List.of(CHANGED), heard);
    }

    @Test
    void aFailedPublishThrowsButTheListenersHereStillGotTheSignal() {
        FakeLiveBus bus = new FakeLiveBus();
        LiveTestDoubles.ManualScheduler scheduler = new LiveTestDoubles.ManualScheduler();
        NatsChangeSignalTransport replica = new NatsChangeSignalTransport(bus, scheduler, "replica-a");
        List<ChangeSignal> heard = new ArrayList<>();
        replica.subscribe(heard::add);
        bus.reachable = false;

        assertThrows(IllegalStateException.class, () -> replica.publish(CHANGED),
                "the caller must see the failure to count it");
        assertEquals(List.of(CHANGED), heard, "the signal is still delivered to the listeners of this replica");
    }

    @Test
    void aFailingListenerDoesNotStopTheOthers() {
        FakeLiveBus bus = new FakeLiveBus();
        NatsChangeSignalTransport replica = new NatsChangeSignalTransport(bus, new LiveTestDoubles.ManualScheduler(), "replica-a");
        List<ChangeSignal> heard = new ArrayList<>();
        replica.subscribe(signal -> {
            throw new IllegalStateException("broken listener");
        });
        replica.subscribe(heard::add);

        replica.publish(CHANGED);

        assertEquals(List.of(CHANGED), heard, "the second listener must get the signal although the first one failed");
    }

    @Test
    void aMessageThatDoesNotParseIsIgnored() {
        FakeLiveBus bus = new FakeLiveBus();
        NatsChangeSignalTransport replica = new NatsChangeSignalTransport(bus, new LiveTestDoubles.ManualScheduler(), "replica-a");
        List<ChangeSignal> heard = new ArrayList<>();
        replica.subscribe(heard::add);

        bus.deliverFromOtherReplica("not a signal".getBytes(StandardCharsets.UTF_8));

        assertTrue(heard.isEmpty(), "a foreign or damaged message must not reach the listeners");
    }

    /** One core subject: every subscriber gets every message, the publisher included, and a down bus refuses both calls. */
    static final class FakeLiveBus implements LiveBus {

        boolean reachable = true;
        private final List<Consumer<byte[]>> handlers = new ArrayList<>();

        @Override
        public void publish(byte[] body) {
            requireReachable();
            for (Consumer<byte[]> handler : List.copyOf(this.handlers)) {
                handler.accept(body);
            }
        }

        @Override
        public void subscribe(Consumer<byte[]> handler) {
            requireReachable();
            this.handlers.add(handler);
        }

        int subscriptions() {
            return this.handlers.size();
        }

        /** A message another replica put on the subject: the same as {@link #publish}, without a local sender. */
        void deliverFromOtherReplica(byte[] body) {
            for (Consumer<byte[]> handler : List.copyOf(this.handlers)) {
                handler.accept(body);
            }
        }

        private void requireReachable() {
            if (!this.reachable) {
                throw new IllegalStateException("NATS is not connected yet");
            }
        }
    }
}
