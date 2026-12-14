package com.wf.mineassault.arch;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

class PlatformBoundaryTest {
    private static Set<String> list(String file) throws IOException {
        Set<String> out = new TreeSet<>();
        for (String l : Files.readAllLines(Path.of(System.getProperty("mineassault.repoRoot")).resolve(file))) {
            String s = l.trim();
            if (!s.isEmpty() && !s.startsWith("#")) {
                out.add(s);
            }
        }
        return out;
    }

    private static String topLevel(JavaClass c) {
        String name = c.getName();
        int nested = name.indexOf('$');
        return nested < 0 ? name : name.substring(0, nested);
    }

    private static Set<String> memberOwners(JavaCall<?> call) {
        Set<String> owners = new HashSet<>();
        owners.add(call.getTargetOwner().getName());
        call.getTarget().resolveMember().ifPresent(unit -> owners.add(unit.getOwner().getName()));
        return owners;
    }

    @Test
    void platformBoundaryRatchet() throws IOException {
        Set<String> classDeny = list("platform-denylist.txt");
        Set<String> memberDeny = list("platform-member-denylist.txt");
        Set<String> baseline = list("platform-bytecode-baseline.txt");
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("com.wf.mineassault");
        Set<String> found = new TreeSet<>();
        for (JavaClass c : classes) {
            String origin = topLevel(c);
            for (Dependency d : c.getDirectDependenciesFromSelf()) {
                String target = d.getTargetClass().getName();
                if (classDeny.contains(target)) {
                    found.add(origin + " -> " + target);
                }
            }
            for (JavaCall<?> call : c.getCodeUnitCallsFromSelf()) {
                for (String owner : memberOwners(call)) {
                    String member = owner + "#" + call.getName();
                    if (memberDeny.contains(member)) {
                        found.add(origin + " -> " + member);
                    }
                }
            }
        }
        Path report = Path.of(System.getProperty("mineassault.boundaryReportDir")).resolve("bytecode-violations.txt");
        Files.createDirectories(report.getParent());
        Files.write(report, found);
        Set<String> added = new TreeSet<>(found);
        added.removeAll(baseline);
        Set<String> stale = new TreeSet<>(baseline);
        stale.removeAll(found);
        Assertions.assertTrue(added.isEmpty(), added.size() + " platform-boundary violation(s) not in "
                + "platform-bytecode-baseline.txt: " + added.stream().limit(50).toList());
        Assertions.assertTrue(stale.isEmpty(), stale.size() + " stale platform-bytecode-baseline.txt entr(ies), "
                + "delete them: " + stale.stream().limit(50).toList());
    }
}
