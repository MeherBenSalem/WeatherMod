package dev.livingworld.client.compat.sodium.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.livingworld.client.compat.sodium.SodiumBridge;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;

/**
 * Carries the mod's tags into the vertices as Sodium packs them. Sodium keeps only the low byte of each light
 * value, so a tag above it is dropped by the packing; it is written into the spare bits of the vertex's
 * material byte here, once the quad is in the buffer.
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.vertex.builder.ChunkMeshBufferBuilder", remap = false)
public abstract class SodiumMeshBufferMixin {
    @Shadow
    @Final
    private int stride;

    @Shadow
    private ByteBuffer buffer;

    @Shadow
    private int vertexCount;

    @Inject(method = "push([Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;I)V",
            at = @At("TAIL"), require = 0)
    private void livingworld$writeTags(ChunkVertexEncoder.Vertex[] vertices, int materialBits, CallbackInfo ci) {
        livingworld$write(this.buffer, this.vertexCount - 4, vertices);
    }

    /** Sodium 0.8 writes the quads its translucency sorter has split up through this one. */
    @Inject(method = "writeExternal", at = @At("TAIL"), require = 0, expect = 0)
    private void livingworld$writeSplitTags(CallbackInfo ci, @Local(argsOnly = true) ByteBuffer target,
                                            @Local(argsOnly = true) int position,
                                            @Local(argsOnly = true) ChunkVertexEncoder.Vertex[] vertices) {
        livingworld$write(target, position, vertices);
    }

    @Unique
    private void livingworld$write(ByteBuffer target, int firstVertex, ChunkVertexEncoder.Vertex[] vertices) {
        int a = vertices[0].light, b = vertices[1].light, c = vertices[2].light, d = vertices[3].light;
        if (((a | b | c | d) & SodiumBridge.TAG_MASK) == 0 || this.stride != SodiumBridge.STRIDE) {
            return;
        }
        SodiumBridge.writeTags(MemoryUtil.memAddress(target, firstVertex * this.stride), a, b, c, d);
    }
}
