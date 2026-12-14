package youyihj.zenutils.impl.runtime;

import stanhebben.zenscript.compiler.EnvironmentClass;
import stanhebben.zenscript.compiler.IEnvironmentGlobal;
import stanhebben.zenscript.expression.ExpressionInvalid;
import stanhebben.zenscript.expression.partial.IPartialExpression;
import stanhebben.zenscript.expression.partial.PartialScriptReference;
import stanhebben.zenscript.util.ZenPosition;
import youyihj.zenutils.impl.mixin.itf.IEnvironmentClassExtension;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

public final class ScopedScriptReference extends PartialScriptReference {

    private final Supplier<ScopedScriptReference> parent;
    private final Map<String, ScopedScriptReference> children = new HashMap<>();
    private EnvironmentClass environmentScript;

    public ScopedScriptReference() {
        this(() -> null);
    }

    private ScopedScriptReference(Supplier<ScopedScriptReference> parent) {
        this.parent = parent;
    }

    public static ScopedScriptReference overlay(ScopedScriptReference parent) {
        return new ScopedScriptReference(() -> parent);
    }

    private ScopedScriptReference findChild(String name) {
        ScopedScriptReference child = children.get(name);
        if (child != null) {
            return child;
        }
        ScopedScriptReference inherited = parent.get();
        return inherited == null ? null : inherited.findChild(name);
    }

    private ScopedScriptReference localChild(String name) {
        return children.computeIfAbsent(name, key ->
                new ScopedScriptReference(() -> {
                    ScopedScriptReference inherited = parent.get();
                    return inherited == null ? null : inherited.findChild(key);
                })
        );
    }

    private EnvironmentClass resolveScript() {
        if (environmentScript != null) {
            return environmentScript;
        }

        ScopedScriptReference inherited = parent.get();
        return inherited == null ? null : inherited.resolveScript();
    }

    @Override
    public void addScriptOrDirectory(EnvironmentClass environmentScript, String[] names) {
        ScopedScriptReference current = this;
        for (String name : names) {
            current = current.localChild(name);
        }
        current.environmentScript = environmentScript;
    }

    @Override
    public IPartialExpression getMember(ZenPosition position, IEnvironmentGlobal environment, String name) {
        // Directory and script references take precedence.
        if (findChild(name) != null) {
            return localChild(name);
        }

        EnvironmentClass script = resolveScript();

        if (script != null) {
            IPartialExpression result = ((IEnvironmentClassExtension) script).getLocalValue(name, position);
            if (result != null) {
                return result;
            } else {
                return environment.getValue(name, position);
            }
        }
        environment.error(position, "Could not get reference: " + name);
        return new ExpressionInvalid(position);
    }
}