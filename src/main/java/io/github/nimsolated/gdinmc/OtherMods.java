package io.github.nimsolated.gdinmc;

import java.util.HashSet;
import java.util.Set;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModFileInfo;
import org.jetbrains.annotations.Nullable;

/** Which classes are another mod's own, by their module, for the object paths on both sides. GDinMC's own are not. */
public final class OtherMods {

    /** The module names of every mod but GDinMC, once the first path asked. Read on the client and server threads. */
    private static volatile @Nullable Set<String> modules;

    private OtherMods() {
    }

    /** Whether {@code type} belongs to a mod other than GDinMC. */
    public static boolean owns(Class<?> type) {
        Set<String> names = modules;
        if (names == null) {
            names = new HashSet<>();
            for (IModFileInfo file : ModList.get().getModFiles()) {
                names.add(file.moduleName());
            }
            names.remove(OtherMods.class.getModule().getName());
            modules = names;
        }
        String module = type.getModule().getName();
        return module != null && names.contains(module);
    }
}
