package com.projectt48.T10.functions;

import com.projectt48.T10.interfaces.RegistrationStepView;
import com.projectt48.T10.records.RegistrationStep;
import com.projectt48.logFacility.LogAPI;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a realm declares as registration steps, checked when the realm registers rather than when
 * somebody reaches the screen: a required step that cannot be shown blocks every account of the
 * realm, and that is better learned at startup than from the first person it locks out.
 */
public final class RegistrationStepDeclarations {

    private RegistrationStepDeclarations() {
        // utility class
    }

    /**
     * Refuses a declaration the completion screen could not honour: a view that is not a
     * {@link RegistrationStepView}, that T10 cannot instantiate (not public, abstract, no public
     * constructor without arguments), or that is declared twice as both required and optional.
     * Nothing is instantiated here — what a constructor does is the host's.
     *
     * @throws IllegalStateException listing every fault found
     */
    public static void check(String realmId, List<RegistrationStep> declared) {
        if (declared == null || declared.isEmpty()) {
            return;
        }
        List<String> faults = new ArrayList<>();
        Map<String, RegistrationStep> seen = new HashMap<>();
        for (RegistrationStep step : declared) {
            if (step == null) {
                continue;
            }
            RegistrationStep first = seen.putIfAbsent(step.id(), step);
            if (first != null) {
                if (first.required() != step.required()) {
                    faults.add(step.id() + " is declared twice, once required and once optional: say which it is");
                } else {
                    LogAPI.warnFor("T10", "RegistrationStepDeclarations", "[T10] Realm " + realmId + " declares the step "
                            + step.id() + " twice: the second declaration is ignored.");
                }
                continue;
            }
            String fault = faultOf(step);
            if (fault != null) {
                faults.add(step.id() + " " + fault);
            }
        }
        if (!faults.isEmpty()) {
            throw new IllegalStateException("[T10] Realm " + realmId + " declares registration steps that cannot be shown: "
                    + String.join("; ", faults) + ".");
        }
    }

    private static String faultOf(RegistrationStep step) {
        Class<?> view = step.view();
        if (!RegistrationStepView.class.isAssignableFrom(view)) {
            return "does not implement RegistrationStepView";
        }
        if (view.isInterface() || Modifier.isAbstract(view.getModifiers())) {
            return "is abstract: T10 cannot build it";
        }
        if (!Modifier.isPublic(view.getModifiers())) {
            return "is not a public class: T10 cannot build it";
        }
        try {
            view.getConstructor();
        } catch (NoSuchMethodException e) {
            return "has no public constructor without arguments";
        }
        return null;
    }
}
