package net.onelitefeather.blackhole.backend.live;

import io.nats.client.Connection;
import io.nats.client.Dispatcher;
import jakarta.inject.Singleton;
import net.onelitefeather.blackhole.backend.events.NatsConnectionProvider;

import java.util.function.Consumer;

/**
 * The {@link LiveBus} over a core NATS subject ({@code blackhole.live.case}) on the one connection of this process. Core publish and
 * subscribe are plain buffer operations, so nothing here blocks a request thread. Not JetStream: the subject is not in the event stream.
 */
@Singleton
public class NatsLiveBus implements LiveBus {

    private final NatsConnectionProvider connections;

    public NatsLiveBus(NatsConnectionProvider connections) {
        this.connections = connections;
    }

    /** @throws IllegalStateException while NATS is not connected */
    @Override
    public void publish(byte[] body) {
        this.connections.connection().publish(ChangeSignalCodec.SUBJECT, body);
    }

    /** @throws IllegalStateException while NATS is not connected; nothing is registered then */
    @Override
    public void subscribe(Consumer<byte[]> handler) {
        Connection connection = this.connections.connection();
        Dispatcher dispatcher = connection.createDispatcher(message -> handler.accept(message.getData()));
        dispatcher.subscribe(ChangeSignalCodec.SUBJECT);
    }
}
