package dev.joost.autowalk.compat;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Gate for the optional mixins: {@code BaritoneApiWaterFallMixin} targets obfuscated names that only mean MovementDescend in Baritone's
 * 1.11.3 api jar. In the standalone jar {@code baritone.dd} is an unrelated interface (Mixin logged an InvalidMixinException), so that mixin
 * is applied only when the installed Baritone is 1.11.3 and carries {@code baritone.api} (the api jar; the unoptimized one has no
 * {@code baritone.dd}).
 */
public final class CompatMixinPlugin implements IMixinConfigPlugin {
    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!mixinClassName.endsWith(".BaritoneApiWaterFallMixin")) return true;
        try {
            var info = net.neoforged.fml.loading.LoadingModList.get().getModFileById(dev.joost.autowalk.backend.BaritoneLoader.MOD_ID);
            if (info == null || info.getMods().stream().noneMatch(m -> "1.11.3".equals(m.getVersion().toString()))) return false;
            var file = info.getFile();
            return java.nio.file.Files.exists(file.findResource("baritone", "api", "BaritoneAPI.class"))
                    && java.nio.file.Files.exists(file.findResource("baritone", "dd.class"));
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    @Override public void onLoad(String mixinPackage) { }
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) { }
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) { }
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) { }
}
