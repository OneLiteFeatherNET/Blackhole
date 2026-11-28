package net.onelitefeather.blackhole.backend.live;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The bus message of a live signal: what it says on the wire, and that a foreign or damaged message is refused. */
class ChangeSignalCodecTest {

    @Test
    void aChangedSignalRoundTripsWithItsOrigin() {
        ChangeSignal signal = ChangeSignal.changed("PUNISHMENT-1", 42L, LiveAudience.STAFF);

        ChangeSignalCodec.Received received = ChangeSignalCodec.decode(ChangeSignalCodec.encode("replica-a", signal)).orElseThrow();

        assertEquals("replica-a", received.origin());
        assertEquals(signal, received.signal());
    }

    @Test
    void aSessionsEndedSignalRoundTrips() {
        ChangeSignal signal = ChangeSignal.sessionsEnded("PUNISHMENT-1");

        ChangeSignalCodec.Received received = ChangeSignalCodec.decode(ChangeSignalCodec.encode("replica-b", signal)).orElseThrow();

        assertEquals(signal, received.signal());
    }

    @Test
    void theWireFormIsOneLineOfTabSeparatedFieldsAndNothingElse() {
        byte[] body = ChangeSignalCodec.encode("replica-a", ChangeSignal.changed("PUNISHMENT-1", 3L, LiveAudience.PLAYER));

        assertEquals("replica-a\tCHANGED\tPLAYER\t3\tPUNISHMENT-1", new String(body, StandardCharsets.UTF_8));
    }

    @Test
    void theSubjectIsTheCoreLiveSubjectNotAnEventSubject() {
        assertEquals("blackhole.live.case", ChangeSignalCodec.SUBJECT);
    }

    @Test
    void aCaseKeyWithAControlCharacterIsRefusedBeforeAnythingIsSent() {
        ChangeSignal hostile = ChangeSignal.changed("PUNISHMENT-1\n", 1L, LiveAudience.PLAYER);

        assertThrows(IllegalArgumentException.class, () -> ChangeSignalCodec.encode("replica-a", hostile));
    }

    @Test
    void anEmptyOriginIsRefusedBeforeAnythingIsSent() {
        ChangeSignal signal = ChangeSignal.changed("PUNISHMENT-1", 1L, LiveAudience.PLAYER);

        assertThrows(IllegalArgumentException.class, () -> ChangeSignalCodec.encode("", signal));
    }

    @Test
    void aMessageWithTooFewFieldsIsNotASignal() {
        assertFalse(ChangeSignalCodec.decode("replica-a\tCHANGED".getBytes(StandardCharsets.UTF_8)).isPresent());
    }

    @Test
    void aMessageWithAnUnknownKindIsNotASignal() {
        Optional<ChangeSignalCodec.Received> decoded =
                ChangeSignalCodec.decode("replica-a\tEXPLODED\tPLAYER\t1\tPUNISHMENT-1".getBytes(StandardCharsets.UTF_8));

        assertFalse(decoded.isPresent());
    }

    @Test
    void aMessageWithANonNumericSeqIsNotASignal() {
        Optional<ChangeSignalCodec.Received> decoded =
                ChangeSignalCodec.decode("replica-a\tCHANGED\tPLAYER\tseven\tPUNISHMENT-1".getBytes(StandardCharsets.UTF_8));

        assertFalse(decoded.isPresent());
    }
}
