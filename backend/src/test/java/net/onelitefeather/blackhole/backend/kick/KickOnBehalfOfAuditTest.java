package net.onelitefeather.blackhole.backend.kick;

import net.onelitefeather.blackhole.backend.audit.AuditAction;
import net.onelitefeather.blackhole.backend.audit.StaffAuditEntry;
import net.onelitefeather.blackhole.backend.kick.dto.KickDTO;
import net.onelitefeather.blackhole.backend.response.ErrorKind;
import net.onelitefeather.blackhole.backend.security.Actor;
import net.onelitefeather.blackhole.backend.security.ActorKind;
import net.onelitefeather.blackhole.backend.support.PunishmentTestBed;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static net.onelitefeather.blackhole.backend.support.PunishmentTestBed.ACTOR;
import static net.onelitefeather.blackhole.backend.support.PunishmentTestBed.OWNER;
import static net.onelitefeather.blackhole.backend.support.PunishmentTestBed.PROXY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A kick the proxy makes for a staff member is audited in that member's name, as a punishment is. */
class KickOnBehalfOfAuditTest {

    private static final UUID STAFF = UUID.nameUUIDFromBytes("staff-on-behalf".getBytes());

    private final PunishmentTestBed bed = new PunishmentTestBed();

    private List<StaffAuditEntry> kickRows() {
        return bed.auditStore.rows().stream().filter(row -> AuditAction.KICK_CREATE.wireName().equals(row.action())).toList();
    }

    @Test
    void aKickOnBehalfOfAStaffMemberIsAuditedWithThatMemberAsActor() {
        KickDTO result = bed.kickService.kick(
                new KickDTO.CreateRequest(OWNER, null, null, "AFK farming", null, STAFF), "kick-obo-1", PROXY);

        assertInstanceOf(KickDTO.Accepted.class, result, "a proxy may kick for a staff member, but got " + result);
        assertEquals(1, kickRows().size(), "exactly one audit row is written for the kick");
        StaffAuditEntry row = kickRows().getFirst();
        assertEquals(STAFF, row.actorOid(), "the audit row names the staff member the kick was made for");
        assertEquals(PROXY.oid(), row.recordedByOid(), "the proxy that made the call is kept as the recorder");
    }

    @Test
    void aKickOnBehalfOfSomeoneFromANonProxyCallerIsRefusedAndAuditsNothing() {
        Actor moderator = new Actor(ACTOR.oid(), "Staff", ActorKind.HUMAN, false, false, false, false);

        KickDTO result = bed.kickService.kick(
                new KickDTO.CreateRequest(OWNER, null, null, "AFK farming", null, STAFF), "kick-obo-2", moderator);

        assertEquals(ErrorKind.VALIDATION, assertInstanceOf(KickDTO.Error.class, result, "only the proxy may name a staff member").kind(),
                "the refusal is the one punish apply gives");
        assertTrue(kickRows().isEmpty(), "a refused kick is not audited");
    }
}
