package youyihj.zenutils.impl.mixin.zenscript;

import crafttweaker.api.event.IEventHandle;
import crafttweaker.util.EventList;
import crafttweaker.util.IEventHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import youyihj.zenutils.impl.util.InternalUtils;

/**
 * @author youyihj
 */
@Mixin(value = EventList.class, remap = false)
public abstract class MixinEventList<T> {
    @Inject(method = "add", at = @At("RETURN"))
    private void registerGenerationHandle(IEventHandler<T> handler, CallbackInfoReturnable<IEventHandle> cir) {
        if (!InternalUtils.isInPermanentContext(handler)) {
            InternalUtils.registerGenerationEventHandle(cir.getReturnValue());
        }
    }
}
