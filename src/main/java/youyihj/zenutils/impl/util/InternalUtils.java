package youyihj.zenutils.impl.util;

import com.google.common.base.Preconditions;
import com.google.common.base.Suppliers;
import com.google.common.reflect.TypeToken;
import crafttweaker.api.data.DataMap;
import crafttweaker.api.data.IData;
import crafttweaker.api.event.IEventHandle;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.discovery.ASMDataTable;
import org.spongepowered.asm.service.MixinService;
import youyihj.zenutils.Reference;
import youyihj.zenutils.ZenUtils;
import youyihj.zenutils.impl.core.ConfigAccessTransformer;
import youyihj.zenutils.impl.member.ClassDataFetcher;
import youyihj.zenutils.impl.member.bytecode.BundledBytesProvider;
import youyihj.zenutils.impl.member.bytecode.BytecodeClassDataFetcher;
import youyihj.zenutils.impl.member.bytecode.ClasspathBytesProvider;
import youyihj.zenutils.impl.member.reflect.ReflectionClassDataFetcher;
import youyihj.zenutils.impl.runtime.ScriptStatus;
import zone.rong.mixinbooter.service.ModDiscoverer;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Type;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * @author youyihj
 */
public final class InternalUtils {
    public static ASMDataTable asmDataTable;

    private static final List<IEventHandle> GENERATION_EVENT_HANDLES = new ArrayList<>();
    private static final Supplier<ClassDataFetcher> CLASS_DATA_FETCHER = Suppliers.memoize(() -> {
        try {
            return new BytecodeClassDataFetcher(
                    new BytecodeClassDataFetcher(new ReflectionClassDataFetcher(Launch.classLoader), new LaunchClassLoaderBytesProvider()),
                    new BundledBytesProvider(
                            new TransformedClassBytesProvider(new ClasspathBytesProvider(Collections.singletonList(Paths.get("mods"))), new StripOptionalTransformer()),
                            new TransformedClassBytesProvider(new DeobfMinecraftBytesProvider(), new ConfigAccessTransformer())
                    )
            );
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    });

    private static ScriptStatus scriptStatus = ScriptStatus.INIT;

    private static final MethodHandle ACTUAL_CLASS_LOADER_GET_CACHED_CLASSES;

    private InternalUtils() {
    }

    static {
        if (Reference.IS_CLEANROOM) {
            try {
                MethodHandles.Lookup lookup = MethodHandles.lookup();
                Class<?> actualClassLoaderClass = Class.forName("top.outlands.foundation.boot.ActualClassLoader");
                ACTUAL_CLASS_LOADER_GET_CACHED_CLASSES = lookup.findVirtual(actualClassLoaderClass, "getCachedClasses", MethodType.methodType(Map.class));
            } catch (Throwable ex) {
                throw new RuntimeException("Failed to initialize ActualClassLoader.getCachedClasses method handle", ex);
            }
        } else {
            ACTUAL_CLASS_LOADER_GET_CACHED_CLASSES = null;
        }
    }

    public static void checkDataMap(IData data) {
        Preconditions.checkArgument(data instanceof DataMap, "data argument must be DataMap");
    }

    public static boolean hasMethod(Class<?> clazz, String methodName, Class<?>... parameterTypes) {
        try {
            clazz.getMethod(methodName, parameterTypes);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    public static boolean isContentTweakerInstalled() {
        return isModLoaded(Reference.MOD_COT);
    }

    public static void registerGenerationEventHandle(IEventHandle handle) {
        GENERATION_EVENT_HANDLES.add(handle);
    }

    public static void cleanGenerationEventHandle() {
        GENERATION_EVENT_HANDLES.forEach(IEventHandle::close);
        GENERATION_EVENT_HANDLES.clear();
    }

    public static void setScriptStatus(ScriptStatus scriptStatus) {
        InternalUtils.scriptStatus = scriptStatus;
    }

    public static ScriptStatus getScriptStatus() {
        return scriptStatus;
    }

    public static Object cloneArray(Object array) {
        Class<?> arrayClass = array.getClass();
        Preconditions.checkArgument(arrayClass.isArray(), "argument should be an array");
        try {
            return MethodHandles.publicLookup()
                    .findVirtual(arrayClass, "clone", MethodType.methodType(Object.class))
                    .bindTo(array)
                    .invokeExact();
        } catch (Throwable e) {
            throw new RuntimeException("Failed to clone the array", e);
        }
    }

    @SuppressWarnings("UnstableApiUsage")
    public static <T extends U, U> Type getSingleItfGenericVariable(Class<T> type, Class<U> itf) {
        return TypeToken.of(type).getSupertype(itf).resolveType(itf.getTypeParameters()[0]).getType();
    }

    public static <T> T make(T origin, Consumer<T> consumer) {
        consumer.accept(origin);
        return origin;
    }

    @SuppressWarnings("unchecked")
    public static <T> T cast(Object o) {
        return (T) o;
    }

    public static ClassDataFetcher getClassDataFetcher() {
        return CLASS_DATA_FETCHER.get();
    }

    public static boolean isClassLoadedOnLCL(String className) {
        if (!Reference.IS_CLEANROOM) {
            return MixinService.getService().getClassTracker().isClassLoaded(className);
        } else {
            try {
                Map<String, Class<?>> cachedClasses = cast(ACTUAL_CLASS_LOADER_GET_CACHED_CLASSES.invoke(Launch.classLoader));
                return cachedClasses.containsKey(className);
            } catch (Throwable e) {
                throw new RuntimeException("Failed to invoke ActualClassLoader.getCachedClasses", e);
            }
        }
    }

    public static boolean isCoreModPhase() {
        return !isClassLoadedOnLCL("net.minecraftforge.fml.common.Loader");
    }

    public static String getLoaderState() {
        if (isCoreModPhase()) {
            return "COREMOD";
        } else {
            return Loader.instance().getLoaderState().toString();
        }
    }

    public static boolean isModLoaded(String modName) {
        for (String presentMod : ModDiscoverer.getPresentMods()) {
            if (presentMod.equalsIgnoreCase(modName)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isInPermanentContext(Object object) {
        return object.getClass().getClassLoader() == ZenUtils.tweaker.getZenModule().getContext(true, false).getClassLoader();
    }
}
