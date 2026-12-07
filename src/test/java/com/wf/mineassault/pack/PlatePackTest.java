package com.wf.mineassault.pack;

import com.google.gson.JsonParser;
import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.wflib.armor.ArmorResolver;
import com.wf.wflib.armor.api.ArmorLayer;
import com.wf.wflib.armor.api.ArmorResult;
import com.wf.wflib.damage.api.Core;
import com.wf.wflib.armor.api.ArmorSpec;
import com.wf.wflib.armor.api.ProtectionType;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shipped default plates against their NIJ 0123.00 reference threats, as the game's own rounds deliver them. */
class PlatePackTest {
    private static final Path DIR = root().resolve("content/packs/ma_defaults_plates/mineassault/ma_plates/armor");

    private static Path root() {
        Path p = Path.of("").toAbsolutePath();
        while (p != null && !Files.isDirectory(p.resolve("content/packs"))) {
            p = p.getParent();
        }
        return p;
    }

    /** Per tier: mm RHA and damage of the hardest reference round at its test velocity. */
    private record Threat(double penMm, double damage) {
    }

    private static final Map<String, Threat> THREATS = Map.of(
            "hg1", new Threat(2.33, 13.1), "hg2", new Threat(2.95, 16.8), "rf1", new Threat(8.13, 12.2),
            "rf2", new Threat(9.4, 11.0), "rf3", new Threat(13.2, 12.0));
    private static final double BACKFACE_BUDGET = 0.15D;

    /** The garment a plate sits in: its impact row is what takes the backface. */
    private static final ArmorSpec BACKING = ArmorSpec.builder("backing", 60_000)
            .row(ProtectionType.IMPACT, 2.0D, 0.35D, 2.0D, 0.0D).build();

    private static Map<String, ArmorDef> plates() throws IOException {
        Map<String, ArmorDef> out = new TreeMap<>();
        try (Stream<Path> files = Files.list(DIR)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                String id = f.getFileName().toString().replace(".json", "");
                List<String> errors = new ArrayList<>();
                ArmorDef d = DefParser.armor(ResourceLocation.fromNamespaceAndPath("ma_plates", id),
                        JsonParser.parseString(Files.readString(f)), (path, message) -> errors.add(path + ": " + message));
                assertTrue(errors.isEmpty(), id + " " + errors);
                assertEquals(ArmorDef.ArmorSlot.INSERT, d.slot(), id);
                out.put(id, d);
            }
        }
        return out;
    }

    private static String tier(String id) {
        return id.substring(0, 3);
    }

    @Test
    void everyPlateStopsItsTierReferenceThreat() throws IOException {
        for (Map.Entry<String, ArmorDef> e : plates().entrySet()) {
            Threat t = THREATS.get(tier(e.getKey()));
            ArmorResult r = ArmorResolver.resolve(List.of(ArmorLayer.pristine(e.getValue().spec())),
                    ProtectionType.KINETIC, t.damage(), 0.0D, 0.0D, t.penMm());
            assertTrue(r.stopped(), e.getKey() + " through=" + r.through());
        }
    }

    @Test
    void backfaceStaysWithinBudgetAtTheReferenceThreat() throws IOException {
        for (Map.Entry<String, ArmorDef> e : plates().entrySet()) {
            Threat t = THREATS.get(tier(e.getKey()));
            ArmorResult r = ArmorResolver.resolve(List.of(ArmorLayer.pristine(e.getValue().spec()),
                    ArmorLayer.pristine(BACKING)), ProtectionType.KINETIC, t.damage(), 0.0D, 0.0D, t.penMm());
            assertTrue(r.blunt() / t.damage() <= BACKFACE_BUDGET,
                    e.getKey() + " backface " + r.blunt() + " of " + t.damage());
        }
    }

    @Test
    void hardCoreBeatsSteelBeforeItBeatsCeramic() throws IOException {
        Map<String, ArmorDef> plates = plates();
        double pen = plates.get("rf2_steel_heavy").protection().get(ProtectionType.KINETIC).rating() * 0.9D;
        double ceramicPen = plates.get("rf3_sic").protection().get(ProtectionType.KINETIC).rating() * 0.9D;
        assertTrue(resolve(plates.get("rf2_steel_heavy"), pen, Core.SOFT).stopped());
        assertTrue(resolve(plates.get("rf2_steel_heavy"), pen, Core.HARD).through() > 0.0D);
        assertTrue(resolve(plates.get("rf3_sic"), ceramicPen, Core.HARD).stopped());
    }

    private static ArmorResult resolve(ArmorDef plate, double pen, Core core) {
        return ArmorResolver.resolve(List.of(ArmorLayer.pristine(plate.spec())), ProtectionType.KINETIC, 12.0D, 0.0D,
                0.0D, pen, core);
    }

    @Test
    void tiersAreOrderedByRating() throws IOException {
        Map<String, Double> floor = new TreeMap<>();
        plates().forEach((id, d) -> floor.merge(tier(id), d.protection().get(ProtectionType.KINETIC).rating(), Math::min));
        List<String> order = List.of("hg1", "hg2", "rf1", "rf2", "rf3");
        for (int i = 1; i < order.size(); i++) {
            assertTrue(floor.get(order.get(i)) > floor.get(order.get(i - 1)), floor.toString());
        }
    }
}
