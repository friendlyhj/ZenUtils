package youyihj.zenutils.impl.mixin.zenscript;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import stanhebben.zenscript.compiler.EnvironmentClass;
import stanhebben.zenscript.expression.partial.IPartialExpression;
import stanhebben.zenscript.symbols.IZenSymbol;
import stanhebben.zenscript.util.ZenPosition;
import youyihj.zenutils.impl.mixin.itf.IEnvironmentClassExtension;
import youyihj.zenutils.impl.zenscript.nat.ZenTypeJavaNative;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * @author youyihj
 */
@Mixin(value = EnvironmentClass.class, remap = false)
public abstract class MixinEnvironmentClass implements IEnvironmentClassExtension {
    @Shadow
    @Final
    private Map<String, IZenSymbol> local;

    private List<String> targets;
    private List<ZenTypeJavaNative> subClasses;

    @Override
    public List<String> getMixinTargets() {
        return targets == null ? Collections.emptyList() : targets;
    }

    @Override
    public void setMixinTargets(List<String> targets) {
        this.targets = targets;
    }

    @Override
    public List<ZenTypeJavaNative> getSuperClasses() {
        return subClasses;
    }

    @Override
    public void setSubClasses(List<ZenTypeJavaNative> superClasses) {
        this.subClasses = superClasses;
    }

    @Override
    public IPartialExpression getLocalValue(String name, ZenPosition position) {
        IZenSymbol symbol = local.get(name);
        return symbol == null ? null : symbol.instance(position);
    }
}
