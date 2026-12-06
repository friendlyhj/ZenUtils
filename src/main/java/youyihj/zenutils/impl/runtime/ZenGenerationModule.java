package youyihj.zenutils.impl.runtime;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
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
import stanhebben.zenscript.symbols.*;
import stanhebben.zenscript.type.ZenType;
import stanhebben.zenscript.util.MethodOutput;
import youyihj.zenutils.api.preprocessor.ReloadablePreprocessor;
import youyihj.zenutils.impl.zenscript.mixin.ZenMixin;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static stanhebben.zenscript.util.ZenTypeUtil.internal;

/**
 * @author youyihj
 */
public class ZenGenerationModule {
    private final ClassLoader parentClassLoader;
    private final Context permanentCtx;
    private Context generationCtx;
    private Context syntaxCtx;

    public ZenGenerationModule(ClassLoader parentClassLoader, ZenUtilsGlobalEnvironment rootEnv) {
        this.parentClassLoader = parentClassLoader;
        this.permanentCtx = new Context(new MyClassLoader(parentClassLoader), rootEnv);
        nextGeneration();
    }

    public void nextPermanent(String loaderName) {
        ZenUtilsGlobalEnvironment previous = permanentCtx.getEnvironment();
        permanentCtx.setEnvironment(new ZenUtilsGlobalEnvironment(previous, loaderName, previous.getScriptReference()));
        generationCtx.getEnvironment().setParent(permanentCtx.getEnvironment());
    }

    public void nextGeneration() {
        generationCtx = new Context(new MyClassLoader(permanentCtx.getClassLoader()), new ZenUtilsGlobalEnvironment(permanentCtx.getEnvironment(), ReloadablePreprocessor.NAME));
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

    public Map<String, byte[]> getPermanentClasses() {
        return permanentCtx.getClassLoader().classBytes;
    }

    public void setClassNamePrefix(String prefix, boolean isPermanent, boolean isSyntax) {
        if (isSyntax) {
            syntaxCtx.getEnvironment().getClassNameGenerator().setPrefix(prefix);
        } else {
            generationCtx.getEnvironment().getClassNameGenerator().setPrefix(prefix);
            if (isPermanent) {
                permanentCtx.getEnvironment().getClassNameGenerator().setPrefix(prefix);
            }
        }
    }

    public Context getContext(boolean isPermanent, boolean isSyntax) {
        return isSyntax ? syntaxCtx : isPermanent ? permanentCtx : generationCtx;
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
                ParsedGlobalValue value = entry.getValue();
                if (value.isGlobal())
                    context.getEnvironment().putValue(entry.getKey(), new SymbolGlobalValue(value, clinitEnvironment), value.getPosition());
                else
                    environmentScript.putValue(entry.getKey(), new SymbolGlobalValue(value, clinitEnvironment), value.getPosition());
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
            if (splitName.length != 0)
                reference.addScriptOrDirectory(environmentScript, Arrays.copyOfRange(splitName, 0, splitName.length - 1));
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

        context.getClassLoader().submit(context.getEnvironment().toLoadClasses());
        MyClassLoader zenMainClassLoader = new MyClassLoader(context.getClassLoader());
        zenMainClassLoader.submit("__ZenMain__", clsMain.toByteArray());
        try {
            return (Runnable) zenMainClassLoader.loadClass("__ZenMain__").newInstance();
        } catch(InstantiationException | IllegalAccessException | ClassNotFoundException e) {
            return null;
        }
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
