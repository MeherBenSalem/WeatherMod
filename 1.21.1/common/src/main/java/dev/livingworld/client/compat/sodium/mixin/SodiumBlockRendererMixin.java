package dev.livingworld.client.compat.sodium.mixin;

import dev.livingworld.client.compat.sodium.SodiumBridge;
import dev.livingworld.client.compat.sodium.SodiumState;
import dev.livingworld.client.render.VegetationWind;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tags the vertices of plants and of sky-facing quads as Sodium's block mesher is about to write them out.
 * One mesher per worker thread, so plain fields are enough.
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false)
public abstract class SodiumBlockRendererMixin {
    @Shadow
    @Final
    private ChunkVertexEncoder.Vertex[] vertices;

    /** Where the block being meshed sits in its section, with its random offset (grass, flowers). */
    @Shadow
    @Final
    private Vector3f posOffset;

    @Unique
    private VegetationWind.Sway livingworld$sway;

    @Inject(method = "renderModel", at = @At("HEAD"), require = 0)
    private void livingworld$noteBlock(BakedModel model, BlockState state, BlockPos pos, BlockPos origin, CallbackInfo ci) {
        this.livingworld$sway = VegetationWind.classify(state);
    }

    @Inject(method = "bufferQuad", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/builder/ChunkMeshBufferBuilder;push([Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;I)V"))
    private void livingworld$tag(CallbackInfo ci) {
        if (!SodiumState.tagging()) {
            return;
        }
        ChunkVertexEncoder.Vertex[] quad = this.vertices;
        boolean up = SodiumBridge.facesUp(quad[0].x, quad[0].y, quad[0].z, quad[1].x, quad[1].y, quad[1].z,
                quad[2].x, quad[2].y, quad[2].z, quad[3].y);
        for (ChunkVertexEncoder.Vertex vertex : quad) {
            vertex.light |= SodiumBridge.blockTag(this.livingworld$sway, up, vertex.y - this.posOffset.y);
        }
    }
}
