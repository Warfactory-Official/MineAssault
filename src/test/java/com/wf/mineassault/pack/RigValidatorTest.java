package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RigValidatorTest {
    private static final Content CONTENT = PackLoader.load(null, PackLoaderTest.PACKS, PackLoaderTest.MODS);

    private static SemanticRig rig(RigRole... roles) {
        JsonObject gltf = new JsonObject();
        JsonArray nodes = new JsonArray();
        for (int i = 0; i < roles.length; i++) {
            RigRole role = roles[i];
            JsonObject node = new JsonObject(), extras = new JsonObject();
            node.addProperty("name", "unrelated_name_" + i);
            extras.addProperty("mineassaultRole", role.key());
            node.add("extras", extras);
            JsonArray position = new JsonArray();
            position.add(0);
            position.add(role == RigRole.SIGHT_REAR || role == RigRole.SIGHT_FRONT ? 1 : 0);
            position.add(role == RigRole.MUZZLE || role == RigRole.SIGHT_FRONT ? -1 : 0);
            node.add("translation", position);
            nodes.add(node);
        }
        gltf.add("nodes", nodes);
        return SemanticRig.read(gltf, ModelAnchors.read(gltf));
    }

    private static boolean mentions(List<String> errors, String part) {
        return errors.stream().anyMatch(s -> s.contains(part));
    }

    @Test
    void gunRequirementsFollowFeedAndAuthoredIronSights() {
        var rifle = CONTENT.guns().get(PackLoaderTest.rl("matestg:rifle"));
        SemanticRig withoutMag = rig(RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE, RigRole.GRIP_RIGHT,
                RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT);
        List<String> errors = RigValidator.gun(rifle, withoutMag, false);
        assertTrue(mentions(errors, "mag_socket required because feed.type = detachable magazine"));
        assertFalse(mentions(errors, "grip_left"), "the support hand is optional");
        assertFalse(mentions(errors, "butt"), "hold is not declared shoulder");
        SemanticRig complete = rig(RigRole.ROOT, RigRole.BREECH, RigRole.MUZZLE, RigRole.GRIP_RIGHT,
                RigRole.SIGHT_REAR, RigRole.SIGHT_FRONT, RigRole.MAG_SOCKET);
        assertTrue(RigValidator.gun(rifle, complete, false).isEmpty());
        assertTrue(mentions(RigValidator.gun(rifle, complete, true), "eject required because accepted ammunition"));

        var launcher = CONTENT.guns().get(PackLoaderTest.rl("matestg:launcher"));
        assertFalse(mentions(RigValidator.gun(launcher, withoutMag, false), "mag_socket"),
                "an internal feed needs no detachable magazine socket");
    }

    @Test
    void independentObjectsRequireOnlyTheirInterfaces() {
        var mag = CONTENT.magazines().get(PackLoaderTest.rl("matest:stanag"));
        assertTrue(mentions(RigValidator.magazine(mag, rig(RigRole.ROOT)), "mount"));
        assertTrue(RigValidator.magazine(mag, rig(RigRole.ROOT, RigRole.MOUNT)).isEmpty(),
                "grab becomes required when procedural manipulation is enabled later");
        var optic = CONTENT.attachments().get(PackLoaderTest.rl("matest:optic"));
        assertTrue(mentions(RigValidator.attachment(optic, rig(RigRole.ROOT, RigRole.MOUNT)), "sight_eye"));
        assertTrue(mentions(RigValidator.attachment(optic, rig(RigRole.ROOT, RigRole.MOUNT)), "sight_lens"));
        assertTrue(RigValidator.attachment(optic,
                rig(RigRole.ROOT, RigRole.MOUNT, RigRole.SIGHT_EYE, RigRole.SIGHT_LENS)).isEmpty());
    }
}
