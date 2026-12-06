package youyihj.zenutils;

import org.apache.commons.lang3.SystemUtils;

/**
 * @author youyihj
 */
public class Reference {
    public static final String MODID = "zenutils";
    public static final String NAME = "ZenUtils";
    public static final String VERSION = "1.28.10";
    public static final String DEPENDENCIES = "required-after:crafttweaker;required-after:mixinbooter@[11.5,);before:contenttweaker;";
    public static final String MOD_COT = "contenttweaker";
    public static final boolean IS_CLEANROOM = !SystemUtils.IS_JAVA_1_8;
    public static final boolean IS_OUTLANDS;

    static {
        boolean t;
        try {
            Class.forName("net.minecraftforge.common.LoaderVersion");
            t = true;
        } catch (ClassNotFoundException e) {
            t = false;
        }
        IS_OUTLANDS = t;
    }
}
