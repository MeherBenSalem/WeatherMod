package dev.livingworld.client.compat.sodium.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.livingworld.client.compat.sodium.SodiumBridge;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tags water vertices in Sodium's fluid mesher, so the patched terrain shader can tell water from glass and
 * ice. Done before the quad is handed to Sodium's translucency sorter, which keeps copies of the vertices.
 * One mesher per worker thread, so a plain field is enough.
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.DefaultFluidRenderer", remap = false)
public abstract class SodiumFluidRendererMixin {
    @Shadow
    @Final
    private ChunkVertexEncoder.Vertex[] vertices;

    @Unique
    private boolean livingworld$water;

    @Inject(method = "render", at = @At("HEAD"), require = 0)
    private void livingworld$noteFluid(CallbackInfo ci, @Local(argsOnly = true) FluidState fluidState) {
        this.livingworld$water = fluidState.is(FluidTags.WATER);
    }

    @Inject(method = "writeQuad", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/terrain/material/Material;isTranslucent()Z"))
    private void livingworld$tag(CallbackInfo ci) {
        if (this.livingworld$water) {
            int tag = SodiumBridge.waterTag();
            for (ChunkVertexEncoder.Vertex vertex : this.vertices) {
                vertex.light |= tag;
            }
        }
    }
}
