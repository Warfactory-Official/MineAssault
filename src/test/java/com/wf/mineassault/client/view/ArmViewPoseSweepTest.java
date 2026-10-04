package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Deterministic render-input sweep; writes every sample and all outliers under build/reports. Inputs cover 60–105° FOV,
 * 0.8–2.4 aspect, 0.27–0.42 view scale, ±13° pitch/roll, ±16° yaw around the TACZ view axis, and typical viewmodel
 * translation ranges. The six anchor pairs are sampled from AK47, AUG, M4A1, MK14, AI AWP, and M1911 TACZ GLBs.
 */
class ArmViewPoseSweepTest {
    private static final int SAMPLES_PER_GUN = 1_000;
    private static final float OUTLIER_Z_METRES = 0.20F;
    private static final long SEED = 0x4D494E4541524DL;

    private record GunSample(String id, Vector3f rightGrip, Vector3f leftGrip) { }

    @Test
    void sweepTaczGripFramesAcrossNormalViewmodelInputsAndWriteOutliers() throws IOException {
        List<GunSample> guns = loadSamples();
        assertTrue(guns.size() >= 5, "sweep should cover several TACZ model frames");
        Path projectRoot = Path.of("").toAbsolutePath();
        while (projectRoot.getParent() != null
                && !Files.exists(projectRoot.resolve("settings.gradle"))
                && !Files.exists(projectRoot.resolve("settings.gradle.kts"))) {
            projectRoot = projectRoot.getParent();
        }
        Path reportDir = projectRoot.resolve(Path.of("build", "reports"));
        Files.createDirectories(reportDir);
        Path allSamples = reportDir.resolve("arm-viewmodel-sweep.csv");
        Path outliers = reportDir.resolve("arm-viewmodel-outliers.csv");
        String header = "gun,sample,fov,aspect,scale,pitch,yaw,roll,tx,ty,tz,"
                + "rightGripX,rightGripY,rightGripZ,leftGripX,leftGripY,leftGripZ,"
                + "rightBodyX,rightBodyY,rightBodyZ,leftBodyX,leftBodyY,leftBodyZ,"
                + "rightInitiallyVisible,leftInitiallyVisible,zCorrection,rightFinallyVisible,leftFinallyVisible,"
                + "rightWristX,rightWristY,rightWristZ,leftWristX,leftWristY,leftWristZ\n";
        int totalOutliers = 0;
        Random random = new Random(SEED);

        try (var allWriter = Files.newBufferedWriter(allSamples, StandardCharsets.UTF_8);
             var outlierWriter = Files.newBufferedWriter(outliers, StandardCharsets.UTF_8)) {
            allWriter.write("# seed=" + SEED + ", samplesPerGun=" + SAMPLES_PER_GUN + "\n" + header);
            outlierWriter.write("# seed=" + SEED + ", outlier if zCorrection > " + OUTLIER_Z_METRES
                    + "m or an arm end remains visible\n" + header);
            for (GunSample gun : guns) {
                for (int sample = 0; sample < SAMPLES_PER_GUN; sample++) {
                    float fov = between(random, 60, 105);
                    float aspect = between(random, 0.8F, 2.4F);
                    float scale = between(random, 0.27F, 0.42F);
                    float pitch = between(random, -0.22F, 0.22F);
                    float yaw = (float) -Math.PI / 2 + between(random, -0.28F, 0.28F);
                    float roll = between(random, -0.12F, 0.12F);
                    float tx = between(random, -0.28F, 0.28F);
                    float ty = between(random, -0.52F, -0.10F);
                    float tz = between(random, -0.45F, 0.25F);
                    Matrix4f viewmodel = new Matrix4f().translation(tx, ty, tz)
                            .rotateXYZ(pitch, yaw, roll).scale(scale);
                    Matrix4f projection = WeaponPose.handProjection(fov, aspect, 0.05F, new Matrix4f());
                    Vector3f rightBody = ArmViewPose.bodyAnchor(false, new Vector3f());
                    Vector3f leftBody = ArmViewPose.bodyAnchor(true, new Vector3f());
                    Vector3f rightWrist = viewmodel.transformPosition(gun.rightGrip, new Vector3f());
                    Vector3f leftWrist = viewmodel.transformPosition(gun.leftGrip, new Vector3f());
                    Vector3f rightEnd = new Vector3f(), leftEnd = new Vector3f();
                    Vector3f rightDirection = new Vector3f(), leftDirection = new Vector3f();
                    Vector4f rightClip = new Vector4f(), leftClip = new Vector4f();
                    boolean rightInitiallyVisible = visible(projection, rightWrist, rightBody,
                            rightEnd, rightDirection, rightClip);
                    boolean leftInitiallyVisible = visible(projection, leftWrist, leftBody,
                            leftEnd, leftDirection, leftClip);
                    float originalZ = viewmodel.m32();
                    float correction = ArmCropCorrection.required(ArmCropCorrection.MAX_METRES, amount -> {
                        viewmodel.m32(originalZ + (float) amount);
                        viewmodel.transformPosition(gun.rightGrip, rightWrist);
                        viewmodel.transformPosition(gun.leftGrip, leftWrist);
                        return visible(projection, rightWrist, rightBody, rightEnd, rightDirection, rightClip)
                                || visible(projection, leftWrist, leftBody, leftEnd, leftDirection, leftClip);
                    });
                    viewmodel.m32(originalZ + correction);
                    viewmodel.transformPosition(gun.rightGrip, rightWrist);
                    viewmodel.transformPosition(gun.leftGrip, leftWrist);
                    boolean rightFinallyVisible = visible(projection, rightWrist, rightBody,
                            rightEnd, rightDirection, rightClip);
                    boolean leftFinallyVisible = visible(projection, leftWrist, leftBody,
                            leftEnd, leftDirection, leftClip);
                    String row = String.format(Locale.ROOT,
                            "%s,%d,%.4f,%.4f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,"
                                    + "%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,"
                                    + "%s,%s,%.4f,%s,%s,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f%n",
                            gun.id, sample, fov, aspect, scale, pitch, yaw, roll, tx, ty, tz,
                            gun.rightGrip.x, gun.rightGrip.y, gun.rightGrip.z,
                            gun.leftGrip.x, gun.leftGrip.y, gun.leftGrip.z,
                            rightBody.x, rightBody.y, rightBody.z, leftBody.x, leftBody.y, leftBody.z,
                            rightInitiallyVisible, leftInitiallyVisible, correction,
                            rightFinallyVisible, leftFinallyVisible,
                            rightWrist.x, rightWrist.y, rightWrist.z, leftWrist.x, leftWrist.y, leftWrist.z);
                    allWriter.write(row);
                    if (correction > OUTLIER_Z_METRES || rightFinallyVisible || leftFinallyVisible) {
                        outlierWriter.write(row);
                        totalOutliers++;
                    }
                    assertFinite(gun.id, rightWrist, leftWrist, rightBody, leftBody, correction);
                }
            }
        }
        System.out.printf(Locale.ROOT, "TACZ arm sweep: %d samples, %d outliers; see %s and %s%n",
                guns.size() * SAMPLES_PER_GUN, totalOutliers, allSamples, outliers);
        assertTrue(Files.size(allSamples) > 10_000, "full sweep data should be accessible");
    }

    private static boolean visible(Matrix4f projection, Vector3f wrist, Vector3f body,
                                   Vector3f end, Vector3f direction, Vector4f clip) {
        return ArmViewPose.armEndVisible(projection, wrist, body, end, direction, clip);
    }

    private static List<GunSample> loadSamples() throws IOException {
        try (InputStream stream = ArmViewPoseSweepTest.class.getResourceAsStream("tacz-arm-samples.csv")) {
            if (stream == null) throw new IOException("missing TACZ arm sample fixture");
            List<GunSample> result = new ArrayList<>();
            for (String line : new String(stream.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (line.isBlank() || line.startsWith("#") || line.startsWith("model,")) continue;
                String[] v = line.split(",");
                result.add(new GunSample(v[0],
                        new Vector3f(Float.parseFloat(v[1]), Float.parseFloat(v[2]), Float.parseFloat(v[3])),
                        new Vector3f(Float.parseFloat(v[4]), Float.parseFloat(v[5]), Float.parseFloat(v[6]))));
            }
            return result;
        }
    }

    private static float between(Random random, float min, float max) {
        return min + random.nextFloat() * (max - min);
    }

    private static void assertFinite(String gun, Vector3f right, Vector3f left, Vector3f bodyRight,
                                     Vector3f bodyLeft, float correction) {
        assertTrue(Float.isFinite(correction), gun + ": depth correction must be finite");
        for (Vector3f vector : List.of(right, left, bodyRight, bodyLeft)) {
            assertTrue(Float.isFinite(vector.x) && Float.isFinite(vector.y) && Float.isFinite(vector.z),
                    gun + ": arm sweep produced a non-finite coordinate");
        }
    }
}
