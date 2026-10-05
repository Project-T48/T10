package com.projectt48.T10.functions;

import com.projectt48.T10.interfaces.RegistrationStepView;
import com.projectt48.T10.records.NewAccount;
import com.projectt48.T10.records.RegistrationStep;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A step the completion screen could not show is refused when the realm registers, not met at runtime. */
class RegistrationStepDeclarationsTest {

    public static class Good extends VerticalLayout implements RegistrationStepView {
        @Override
        public void initialise(NewAccount account, Runnable onComplete) {
        }
    }

    public static class NotAStepView extends VerticalLayout {
    }

    public abstract static class Abstract extends VerticalLayout implements RegistrationStepView {
    }

    static class NotPublic extends VerticalLayout implements RegistrationStepView {
        @Override
        public void initialise(NewAccount account, Runnable onComplete) {
        }
    }

    public static class NeedsArgument extends VerticalLayout implements RegistrationStepView {
        public NeedsArgument(String name) {
        }

        @Override
        public void initialise(NewAccount account, Runnable onComplete) {
        }
    }

    public class InnerNeedsItsOuter extends VerticalLayout implements RegistrationStepView {
        @Override
        public void initialise(NewAccount account, Runnable onComplete) {
        }
    }

    private static String refusalOf(RegistrationStep... steps) {
        return assertThrows(IllegalStateException.class,
                () -> RegistrationStepDeclarations.check("R", List.of(steps))).getMessage();
    }

    @Test
    @DisplayName("A sound declaration, or none, goes through")
    void soundDeclarationsPass() {
        assertDoesNotThrow(() -> RegistrationStepDeclarations.check("R", null));
        assertDoesNotThrow(() -> RegistrationStepDeclarations.check("R", List.of()));
        assertDoesNotThrow(() -> RegistrationStepDeclarations.check("R", List.of(RegistrationStep.required(Good.class))));
    }

    @Test
    @DisplayName("A view that is not a RegistrationStepView is refused, and named")
    void notAStepView() {
        String message = refusalOf(RegistrationStep.required(NotAStepView.class));

        assertTrue(message.contains(NotAStepView.class.getName()) && message.contains("RegistrationStepView"), message);
        assertTrue(message.contains("Realm R"), message);
    }

    @Test
    @DisplayName("A view T10 cannot build is refused: abstract, not public, no public empty constructor, inner class")
    void unbuildableViews() {
        assertTrue(refusalOf(RegistrationStep.required(Abstract.class)).contains("abstract"));
        assertTrue(refusalOf(RegistrationStep.optional(NotPublic.class)).contains("not a public class"));
        assertTrue(refusalOf(RegistrationStep.required(NeedsArgument.class)).contains("constructor without arguments"));
        assertTrue(refusalOf(RegistrationStep.required(InnerNeedsItsOuter.class)).contains("constructor without arguments"));
    }

    @Test
    @DisplayName("Every fault is listed at once, not one per restart")
    void everyFaultIsListed() {
        String message = refusalOf(RegistrationStep.required(NotAStepView.class), RegistrationStep.required(Good.class),
                RegistrationStep.optional(NeedsArgument.class));

        assertTrue(message.contains(NotAStepView.class.getName()) && message.contains(NeedsArgument.class.getName()), message);
        assertTrue(!message.contains(Good.class.getName()), message);
    }

    @Test
    @DisplayName("The same view declared both required and optional is ambiguous, and refused; declared alike twice, it is only ignored")
    void duplicates() {
        assertTrue(refusalOf(RegistrationStep.required(Good.class), RegistrationStep.optional(Good.class))
                .contains("declared twice"));

        assertDoesNotThrow(() -> RegistrationStepDeclarations.check("R",
                List.of(RegistrationStep.required(Good.class), RegistrationStep.required(Good.class))));
    }
}
