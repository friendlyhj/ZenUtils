package youyihj.zenutils.impl.runtime;

import org.objectweb.asm.*;
import stanhebben.zenscript.ZenParsedFile;
import stanhebben.zenscript.compiler.EnvironmentClass;
import stanhebben.zenscript.compiler.EnvironmentMethod;
import stanhebben.zenscript.compiler.IEnvironmentMethod;
import stanhebben.zenscript.compiler.ZenClassWriter;
import stanhebben.zenscript.definitions.ParsedFunction;
import stanhebben.zenscript.definitions.ParsedFunctionArgument;
import stanhebben.zenscript.definitions.ParsedGlobalValue;
import stanhebben.zenscript.definitions.zenclasses.ParsedZenClass;
import stanhebben.zenscript.expression.partial.PartialScriptReference;
import stanhebben.zenscript.statements.Statement;
import stanhebben.zenscript.statements.StatementReturn;
import stanhebben.zenscript.symbols.SymbolArgument;
import stanhebben.zenscript.symbols.SymbolGlobalValue;
import stanhebben.zenscript.symbols.SymbolZenClass;
import stanhebben.zenscript.symbols.SymbolZenStaticMethod;
import stanhebben.zenscript.type.ZenType;
import stanhebben.zenscript.util.MethodOutput;
import youyihj.zenutils.api.preprocessor.ReloadablePreprocessor;
import youyihj.zenutils.impl.util.InternalUtils;
import youyihj.zenutils.impl.zenscript.mixin.ZenMixin;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.*;

import static stanhebben.zenscript.util.ZenTypeUtil.internal;

/**
 * @author youyihj
 */
public class ZenGenerationModule {
    public static final String RELOAD_PREFIX = "__ZU_RELOAD__";

    private final ClassLoader parentClassLoader;

    /**
     * un-reloadable scripts (P),
     * classes would not be collected, all scripts can access its members
     */
    private final Context permanentCtx;

    /**
     * scripts in bootstrap phase (P + G0),
     * classes would not be collected, but only scripts in bootstrap phase can access its members
     */
    private final Context bootstrapCtx;

    /**
     * reloadable scripts when reloading scripts (G1-GX),
     * classes would be collected after reloading again, only scripts in the same context can access its members
     */
    private Context generationCtx;

    /**
     * standalone syntax checking environment,
     * which would be discarded when complete syntax command
     */
    private Context syntaxCtx;

    /**
     * Class names in G0
     */
    private final Set<String> bootstrapGenerationClasses = new HashSet<>();

    public ZenGenerationModule(ClassLoader parentClassLoader, ZenUtilsGlobalEnvironment rootEnv) {
        this.parentClassLoader = parentClassLoader;

        MyClassLoader boostrapClassLoader = new MyClassLoader(parentClassLoader);
        this.permanentCtx = new Context(boostrapClassLoader, new ZenUtilsGlobalEnvironment(rootEnv, ""));
        this.bootstrapCtx = new Context(boostrapClassLoader, new ZenUtilsGlobalEnvironment(rootEnv, ""));
    }

    public void nextPermanent(String loaderName) {
        extendEnvironment(permanentCtx, loaderName);
        extendEnvironment(bootstrapCtx, loaderName);
    }

    public void nextGeneration() {
        // actually, bootstrapCtx.getClassLoader() == permanentCtx.getClassLoader()
        // clarify that the G1-GX stage can access P and G0 at runtime, but can only access P at compile time
        generationCtx = new Context(new MyClassLoader(bootstrapCtx.getClassLoader()), new ZenUtilsGlobalEnvironment(permanentCtx.getEnvironment(), ReloadablePreprocessor.NAME));
    }

    public void nextSyntax(String loaderName) {
        if (syntaxCtx == null) {
            syntaxCtx = new Context(new MyClassLoader(parentClassLoader), new ZenUtilsGlobalEnvironment(null, loaderName));
        } else {
            ZenUtilsGlobalEnvironment previous = syntaxCtx.getEnvironment();
            syntaxCtx.setEnvironment(new ZenUtilsGlobalEnvironment(previous, loaderName, previous.getScriptReference()));
        }
    }

    public void clearSyntaxContext() {
        syntaxCtx = null;
    }

    public Map<String, byte[]> getBootstrapClasses() {
        return permanentCtx.getClassLoader().classBytes;
    }

    public void setClassNamePrefix(String prefix, boolean isPermanent, boolean isSyntax) {
        Context context = getContext(isPermanent, isSyntax);
        if (context == generationCtx) {
            prefix = RELOAD_PREFIX + prefix;
        }
        context.getEnvironment().getClassNameGenerator().setPrefix(prefix);
    }

    public Context getContext(boolean isPermanent, boolean isSyntax) {
        if (isSyntax) {
            return syntaxCtx;
        }
        if (generationCtx == null) {
            return bootstrapCtx;
        }
        return isPermanent ? permanentCtx : generationCtx;
    }

    // modified from zs ZenModule
    public Runnable compileScript(String mainFileName, ZenParsedFile script, boolean debug, boolean isPermanent, boolean isSyntax) {
        Context context = getContext(isPermanent, isSyntax);

        ClassWriter clsMain = new ZenClassWriter(ClassWriter.COMPUTE_FRAMES);
        clsMain.visitSource(mainFileName, null);

        clsMain.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "__ZenMain__", null, internal(Object.class), new String[]{internal(Runnable.class)});
        MethodOutput mainRun = new MethodOutput(clsMain, Opcodes.ACC_PUBLIC, "run", "()V", null, null);
        mainRun.start();

        ClassWriter clsScript = new ZenClassWriter(ClassWriter.COMPUTE_FRAMES);
        clsScript.visitSource(script.getFileName(), null);
        EnvironmentClass environmentScript = new EnvironmentClass(clsScript, script.getEnvironment());

        clsScript.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, script.getClassName().replace('.', '/'), null, internal(Object.class), new String[]{internal(Runnable.class)});

        if (!script.getClasses().isEmpty()) {
            for (Map.Entry<String, ParsedZenClass> entry : script.getClasses().entrySet()) {
                environmentScript.putValue(entry.getKey(), new SymbolZenClass(entry.getValue().type), entry.getValue().position);
            }
        }


        if (!script.getGlobals().isEmpty()) {
            MethodOutput clinit = new MethodOutput(clsScript, Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
            EnvironmentMethod clinitEnvironment = new EnvironmentMethod(clinit, environmentScript);
            clinit.start();

            for (Map.Entry<String, ParsedGlobalValue> entry : script.getGlobals().entrySet()) {
                String name = entry.getKey();
                ParsedGlobalValue value = entry.getValue();
                SymbolGlobalValue symbolGlobalValue = new SymbolGlobalValue(value, clinitEnvironment);
                if (value.isGlobal()) {
                    context.getEnvironment().putValue(name, symbolGlobalValue, value.getPosition());
                    if (context == bootstrapCtx && isPermanent) {
                        permanentCtx.getEnvironment().putValue(name, symbolGlobalValue, value.getPosition());
                    }
                } else {
                    environmentScript.putValue(name, symbolGlobalValue, value.getPosition());
                }
            }

            clinit.ret();
            clinit.end();
        }

        if (!script.getFunctions().isEmpty() || !script.getGlobals().isEmpty() || !script.getClasses().isEmpty()) {
            String fileName = script.getFileName();
            if (fileName.startsWith("scripts.zip" + File.separator))
                fileName = fileName.substring(12);

            String[] splitName = fileName.replaceAll("\\.zip", "").split(String.format("\\.|\\%s", File.separator));
            PartialScriptReference reference = context.getEnvironment().getScriptReference();
            if (splitName.length != 0) {
                String[] path = Arrays.copyOfRange(splitName, 0, splitName.length - 1);
                reference.addScriptOrDirectory(environmentScript, path);
                if (context == bootstrapCtx && isPermanent) {
                    permanentCtx.getEnvironment().getScriptReference().addScriptOrDirectory(environmentScript, path);
                }
            }
        }

        for (Map.Entry<String, ParsedFunction> function : script.getFunctions().entrySet()) {
            ParsedFunction fn = function.getValue();
            environmentScript.putValue(function.getKey(), new SymbolZenStaticMethod(script.getClassName(), fn.getName(), fn.getSignature(), fn.getArguments(), fn.getReturnType()), fn.getPosition());
        }
        for (Map.Entry<String, ParsedFunction> function : script.getFunctions().entrySet()) {
            ParsedFunction fn = function.getValue();

            String signature = fn.getSignature();
            MethodOutput methodOutput = new MethodOutput(clsScript, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, function.getKey(), signature, null, null);
            EnvironmentMethod methodEnvironment = new EnvironmentMethod(methodOutput, environmentScript);

            List<ParsedFunctionArgument> arguments = function.getValue().getArguments();
            for (int i = 0, j = 0; i < arguments.size(); i++) {
                ParsedFunctionArgument argument = arguments.get(i);
                methodEnvironment.putValue(argument.getName(), new SymbolArgument(i + j, argument.getType()), fn.getPosition());
                if (argument.getType().isLarge())
                    ++j;
            }

            methodOutput.start();
            Statement[] statements = fn.getStatements();
            for (Statement statement : statements) {
                statement.compile(methodEnvironment);
            }
            if (function.getValue().getReturnType() != ZenType.VOID) {
                if (statements.length > 0 && statements[statements.length - 1] instanceof StatementReturn) {
                    if (((StatementReturn) statements[statements.length - 1]).getExpression() != null) {
                        fn.getReturnType().defaultValue(fn.getPosition()).compile(true, methodEnvironment);
                        methodOutput.returnType(fn.getReturnType().toASMType());
                    }
                } else {
                    fn.getReturnType().defaultValue(fn.getPosition()).compile(true, methodEnvironment);
                    methodOutput.returnType(fn.getReturnType().toASMType());
                }
            } else if (statements.length == 0 || !(statements[statements.length - 1] instanceof StatementReturn)) {
                methodOutput.ret();
            }
            methodOutput.end();
        }

        if (!script.getStatements().isEmpty()) {
            MethodOutput scriptOutput = new MethodOutput(clsScript, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "__script__", "()V", null, null);
            IEnvironmentMethod functionMethod = new EnvironmentMethod(scriptOutput, environmentScript);
            // scriptOutput.enableDebug();
            scriptOutput.start();
            for (Statement statement : script.getStatements()) {
                statement.compile(functionMethod);
            }
            scriptOutput.ret();
            scriptOutput.end();

            mainRun.invokeStatic(script.getClassName().replace('.', '/'), "__script__", "()V");
        }

        clsScript.visitEnd();
        context.getEnvironment().putClass(script.getClassName(), clsScript.toByteArray());

        mainRun.ret();
        mainRun.end();
        clsMain.visitEnd();

        MethodVisitor constructor = clsMain.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();

        // debug: output classes
        if (debug) {
            try {
                File outputDir = new File("generated");
                outputDir.mkdir();

                for (String className : context.getEnvironment().getClassNames()) {
                    File outputFile = new File(outputDir, className.replace('.', '/') + ".class");

                    if (!outputFile.getParentFile().exists()) {
                        outputFile.getParentFile().mkdirs();
                    }

                    FileOutputStream output = new FileOutputStream(outputFile);
                    output.write(context.getEnvironment().getClass(className));
                    output.close();
                }
            } catch (IOException ex) {
                ex.printStackTrace();
            }
        }

        submitCompiledClasses(context, isPermanent);
        MyClassLoader zenMainClassLoader = new MyClassLoader(context.getClassLoader());
        zenMainClassLoader.submit("__ZenMain__", clsMain.toByteArray());
        try {
            return (Runnable) zenMainClassLoader.loadClass("__ZenMain__").newInstance();
        } catch(InstantiationException | IllegalAccessException | ClassNotFoundException e) {
            return null;
        }
    }

    public boolean isPermanentClass(Class<?> clazz) {
        if (clazz.getClassLoader() != bootstrapCtx.getClassLoader()) {
            return false;
        }
        return !bootstrapGenerationClasses.contains(clazz.getName());
    }

    private void extendEnvironment(Context context, String loaderName) {
        ZenUtilsGlobalEnvironment prev = context.getEnvironment();
        context.setEnvironment(new ZenUtilsGlobalEnvironment(prev, loaderName, prev.getScriptReference()));
    }

    private void submitCompiledClasses(Context context, boolean isPermanent) {
        ZenUtilsGlobalEnvironment environment = context.getEnvironment();

        Map<String, byte[]> pending = environment.pendingClasses();

        if (context == syntaxCtx) {
            context.getClassLoader().submit(pending);
            environment.clearPendingClasses();
            return;
        }

        Map<String, byte[]> permanentClasses = new HashMap<>();
        Map<String, byte[]> privateClasses = new HashMap<>();

        pending.forEach((name, bytecode) -> {
            boolean shouldPromote;

            if (getGeneratedInterfaceDescriptor(bytecode) != null) {
                shouldPromote = canPromoteInterface(bytecode, pending, context, isPermanent, new HashSet<>());
            } else {
                shouldPromote = isPermanent;
            }

            if (shouldPromote) {
                permanentClasses.put(name, bytecode);
            } else {
                privateClasses.put(name, bytecode);
            }
        });

        ZenUtilsGlobalEnvironment permanentEnv = permanentCtx.getEnvironment();

        permanentClasses.forEach((name, bytecode) -> {
            permanentEnv.registerSharedClass(name, bytecode);
            if (context == generationCtx) {
                environment.removeLocalClass(name);
            }
        });

        permanentCtx.getClassLoader().submit(permanentClasses);
        context.getClassLoader().submit(privateClasses);

        if (context == bootstrapCtx && !isPermanent) {
            pending.keySet().forEach(name -> bootstrapGenerationClasses.add(name.replace('/', '.')));
        }

        environment.clearPendingClasses();
    }

    private static String getGeneratedInterfaceDescriptor(byte[] bytecode) {
        if (bytecode == null || bytecode.length == 0) {
            return null;
        }

        ClassReader reader = new ClassReader(bytecode);
        if (!reader.getClassName().endsWith("_generated_interface")) {
            return null;
        }
        if ((reader.getAccess() & Opcodes.ACC_INTERFACE) == 0 || (reader.getAccess() & Opcodes.ACC_SYNTHETIC) == 0) {
            return null;
        }

        String[] result = new String[1];
        reader.accept(new ClassVisitor(Opcodes.ASM5) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                if ("accept".equals(name)) {
                    result[0] = descriptor;
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

        return result[0];
    }

    private boolean canPromoteInterface(byte[] bytecode, Map<String, byte[]> pending, Context context, boolean isPermanent, Set<String> visiting) {
        String descriptor = getGeneratedInterfaceDescriptor(bytecode);
        if (descriptor == null) {
            return false;
        }
        for (Type type : Type.getArgumentTypes(descriptor)) {
            if (!isPermanentType(type, pending, context, isPermanent, visiting)) {
                return false;
            }
        }
        return isPermanentType(Type.getReturnType(descriptor), pending, context, isPermanent, visiting);
    }

    private boolean isPermanentType(Type type, Map<String, byte[]> pending, Context context, boolean isPermanent, Set<String> visiting) {
        if (type.getSort() == Type.ARRAY) {
            return isPermanentType(type.getElementType(), pending, context, isPermanent, visiting);
        }
        if (type.getSort() != Type.OBJECT) {
            return true;
        }

        String name = type.getInternalName();
        String binaryName = name.replace('/', '.');

        // Already owned by the permanent context
        if (permanentCtx.getEnvironment().containsClass(name) || permanentCtx.getEnvironment().containsClass(binaryName)) {
            return true;
        }

        // Generated in the current compilation batch
        byte[] bytes = lookupClass(pending, name);

        if (bytes != null) {
            // Ordinary classes inherit the script's ownership.
            if (getGeneratedInterfaceDescriptor(bytes) == null) {
                return isPermanent;
            }

            // Prevent recursive dependency cycles
            if (!visiting.add(name)) {
                return false;
            }
            try {
                return canPromoteInterface(bytes, pending, context, isPermanent, visiting);
            } finally {
                visiting.remove(name);
            }
        }

        // Previously generated non-permanent class.
        bytes = context.getEnvironment().getClass(name);

        if (bytes == null || bytes.length == 0) {
            bytes = context.getEnvironment().getClass(binaryName);
        }

        if (bytes != null && bytes.length != 0) {
            return false;
        }

        // External Java / mod class
        try {
            InternalUtils.getClassDataFetcher().forName(binaryName);
            return true;
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Cannot determine class ownership: " + name, e);
        }
    }

    private static byte[] lookupClass(Map<String, byte[]> classes, String internalName) {
        byte[] bytes = classes.get(internalName);
        if (bytes == null) {
            bytes = classes.get(internalName.replace('/', '.'));
        }
        return bytes;
    }

    public static class MyClassLoader extends ClassLoader {
        private final Map<String, byte[]> classBytes = new HashMap<>();

        public MyClassLoader(ClassLoader parent) {
            super(parent);
        }

        public synchronized void submit(String className, byte[] bytes) {
            classBytes.put(className, bytes);
        }

        public synchronized void submit(Map<String, byte[]> bytecodes) {
            classBytes.putAll(bytecodes);
        }

        @Override
        public Class<?> findClass(String name) throws ClassNotFoundException {
            if (ZenMixin.isNonMixinClassInjected(name)) {
                // let LCL load them
                throw new ClassNotFoundException(name);
            }

            byte[] bytes = classBytes.get(name);
            if (bytes == null) {
                throw new ClassNotFoundException(name);
            }
            return defineClass(name, bytes, 0, bytes.length);
        }
    }

    public static class Context {
        private final MyClassLoader classLoader;
        private ZenUtilsGlobalEnvironment environment;

        public Context(MyClassLoader classLoader, ZenUtilsGlobalEnvironment environment) {
            this.classLoader = classLoader;
            this.environment = environment;
        }

        public MyClassLoader getClassLoader() {
            return classLoader;
        }

        public ZenUtilsGlobalEnvironment getEnvironment() {
            return environment;
        }

        public void setEnvironment(ZenUtilsGlobalEnvironment environment) {
            this.environment = environment;
        }
    }
}
