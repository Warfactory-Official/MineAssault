package com.wf.mineassault.arch;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

/** Package deps ({@code <sys>..}, {@code mixin.<sys>..}) within own system + {@code requires()}; mandatory systems = one block (mutual deps allowed). Gametests exempt. */
@AnalyzeClasses(packages = "com.wf.mineassault",
        importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class SystemBoundaryTest {
    private static final String ROOT = "com.wf.mineassault.";
    private static final Map<String, Set<String>> ALLOWED = new HashMap<>();

    static {
        Set<String> block = new HashSet<>();
        MineAssault.SYSTEMS.stream().filter(MineAssaultSystem::mandatory).forEach(s -> block.add(s.id()));
        for (MineAssaultSystem s : MineAssault.SYSTEMS) {
            Set<String> allowed = new HashSet<>(s.requires());
            allowed.add(s.id());
            if (s.mandatory()) {
                allowed.addAll(block);
            }
            ALLOWED.put(s.id(), allowed);
        }
    }

    private static String system(String pkg) {
        if (!pkg.startsWith(ROOT)) {
            return null;
        }
        String[] parts = pkg.substring(ROOT.length()).split("\\.");
        String id = parts[0].equals("mixin") && parts.length > 1 ? parts[1] : parts[0];
        return ALLOWED.containsKey(id) ? id : null;
    }

    @ArchTest
    static final ArchRule systemsUseOnlyRequiredSystems = classes()
            .that(resideInAPackage("com.wf.mineassault..")).and(not(resideInAPackage("..gametest..")))
            .should(new ArchCondition<JavaClass>("depend only on their own system and the systems it requires") {
                @Override
                public void check(JavaClass c, ConditionEvents events) {
                    String own = system(c.getPackageName());
                    if (own == null) {
                        return;
                    }
                    for (Dependency d : c.getDirectDependenciesFromSelf()) {
                        String target = system(d.getTargetClass().getPackageName());
                        if (target != null && !ALLOWED.get(own).contains(target)) {
                            events.add(SimpleConditionEvent.violated(d, d.getDescription()));
                        }
                    }
                }
            });
}
