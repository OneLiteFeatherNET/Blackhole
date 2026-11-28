package net.onelitefeather.blackhole.backend.live;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * The wire form of a {@link ChangeSignal} on the live bus: one line of tab separated fields, {@code origin, kind, audience, seq, caseKey}.
 * The origin names the replica that sent it, so the sender can ignore its own message. The line carries nothing else: no text, name or
 * file name. A message that does not parse is dropped by the caller; a lost signal only costs latency.
 */
final class ChangeSignalCodec {

    /** The core NATS subject every replica subscribes to. Not a JetStream subject: nothing is stored or replayed. */
    static final String SUBJECT = "blackhole.live.case";

    private static final String SEPARATOR = "\t";
    private static final int FIELDS = 5;

    /** A decoded message: who sent it and what it says. */
    record Received(String origin, ChangeSignal signal) {
    }

    private ChangeSignalCodec() {
        throw new UnsupportedOperationException("This class cannot be instantiated");
    }

    /**
     * @param origin the sending replica's id, non-empty and free of control characters
     * @param signal the signal; its case key must be non-empty and free of control characters
     * @return the message body
     * @throws IllegalArgumentException if a field could not be split again on decode
     */
    static byte[] encode(String origin, ChangeSignal signal) {
        requireToken(origin, "origin");
        requireToken(signal.caseKey(), "case key");
        String line = String.join(SEPARATOR, origin, signal.kind().name(), signal.audience().name(),
                Long.toString(signal.seq()), signal.caseKey());
        return line.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * @param body the bytes of a bus message
     * @return the decoded message, or empty when the bytes are not one of ours
     */
    static Optional<Received> decode(byte[] body) {
        String[] fields = new String(body, StandardCharsets.UTF_8).split(SEPARATOR, FIELDS);
        if (fields.length != FIELDS) {
            return Optional.empty();
        }
        try {
            ChangeSignal signal = new ChangeSignal(fields[4], Long.parseLong(fields[3]),
                    LiveAudience.valueOf(fields[2]), ChangeSignal.Kind.valueOf(fields[1]));
            return Optional.of(new Received(fields[0], signal));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private static void requireToken(String value, String what) {
        if (value == null || value.isEmpty() || value.chars().anyMatch(c -> c < 0x20)) {
            throw new IllegalArgumentException("A live signal's " + what + " must be non-empty without control characters");
        }
    }
}
