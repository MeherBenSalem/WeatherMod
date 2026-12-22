package dev.livingworld.neoforge.compat.sodium;

import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.moddiscovery.ModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Applies the Sodium mixins only when Sodium is installed, and only for the 0.6 to 0.8 lines the hooks
 * were written against. With any other version (or none, or with Embeddium instead) nothing here
 * touches anything, and water, sway and seasonal foliage simply stay off under Sodium.
 */
public final class SodiumMixinPlugin implements IMixinConfigPlugin {
    private static final String MOD_ID = "sodium";

    private boolean apply;

    @Override
    public void onLoad(String mixinPackage) {
        apply = false;
        // To tell whether something seen under Sodium comes from here: -Dlivingworld.sodium.bridge=false.
        if ("false".equals(System.getProperty("livingworld.sodium.bridge"))) {
            return;
        }
        // Mixin configurations are read before the mods themselves are constructed, so the list of mod
        // files that were found is all there is to ask.
        ModFileInfo file = LoadingModList.get().getModFileById(MOD_ID);
        if (file == null) {
            return;
        }
        for (IModInfo mod : file.getMods()) {
            if (MOD_ID.equals(mod.getModId())) {
                apply = mod.getVersion().toString().matches("0\\.[678]\\..*");
            }
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return apply;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
