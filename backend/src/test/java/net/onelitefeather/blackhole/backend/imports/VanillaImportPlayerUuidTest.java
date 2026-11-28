package net.onelitefeather.blackhole.backend.imports;

import io.micronaut.json.JsonMapper;
import net.onelitefeather.blackhole.backend.imports.service.ImportTemplateResolver;
import net.onelitefeather.blackhole.backend.imports.service.VanillaImportService;
import net.onelitefeather.blackhole.backend.profile.PunishmentProfileEntity;
import net.onelitefeather.blackhole.backend.punishment.PunishmentEntity;
import net.onelitefeather.blackhole.backend.support.PunishmentTestBed;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static net.onelitefeather.blackhole.backend.support.PunishmentTestBed.ACTOR;
import static net.onelitefeather.blackhole.backend.support.PunishmentTestBed.step;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** A vanilla import knows the player's UUID from banned-players.json and must hand it to the stored punishment. */
class VanillaImportPlayerUuidTest {

    private static final UUID PLAYER = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");

    private final PunishmentTestBed bed = new PunishmentTestBed();

    @Test
    void anImportedBanStoresThePlayerUuidFromTheVanillaEntry() throws Exception {
        this.bed.givenTemplate("griefing", "network", null, step("P7D", 100));
        String players = "[{\"uuid\":\"" + PLAYER + "\",\"name\":\"Griefer\",\"created\":\"2026-01-01 10:00:00 +0000\","
                + "\"source\":\"Console\",\"expires\":\"forever\",\"reason\":\"Griefing\"}]";
        VanillaImportService importer = new VanillaImportService(JsonMapper.createDefault(), this.bed.punishments.repository(),
                this.bed.profiles.repository(), this.bed.eloBed.events, this.bed.profileCache,
                new ImportTemplateResolver(this.bed.templates.repository(), this.bed.eloBed.sections), this.bed.cases.timeline,
                this.bed.eloBed.clock, this.bed.audit);

        importer.importVanillaBans(players.getBytes(StandardCharsets.UTF_8), null, "griefing", null, false, ACTOR);

        PunishmentProfileEntity profile = this.bed.profiles.repository().findById(UUIDHasher.hash(PLAYER)).orElseThrow();
        PunishmentEntity imported = profile.getActive().get("network");
        assertNotNull(imported, "the import created an active network ban");
        assertEquals(PLAYER, imported.getPlayerUuid(), "the imported ban keeps the UUID the vanilla list gave");
    }
}
