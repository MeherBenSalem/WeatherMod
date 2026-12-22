package dev.livingworld.client.compat.sodium;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.livingworld.client.render.VegetationWind;
import dev.livingworld.client.render.WaterShading;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.system.MemoryUtil;

/**
 * What the mod does inside Sodium (0.6 to 0.8) while it works: tagging vertices as Sodium meshes a chunk, and
 * feeding the patched terrain shader when a terrain pass begins.
 *
 * <p>Nothing in this class mentions a class of Sodium's. The hooks that call it are mixins into Sodium
 * itself, in the {@code mixin} package next to it; Sodium's own code is the same on Fabric and NeoForge, so
 * both loaders share them.
 *
 * <p>See {@link SodiumShaders} for what the tags mean and how the shader reads them.
 */
public final class SodiumBridge {
    /** Texture units for the water shader's own textures, clear of the two Sodium uses (0 and 1). */
    private static final int UNIT_SCENE = 5, UNIT_DEPTH = 6, UNIT_NOISE = 7, UNIT_COLUMNS = 8;

    /** While a quad is on its way to the vertex buffer its tag rides above the block light, which Sodium cuts off at a byte. */
    private static final int TAG_SHIFT = 8;
    public static final int TAG_MASK = 31 << TAG_SHIFT;
    /** The size of one vertex in Sodium's terrain format, and where its material byte is. */
    public static final int STRIDE = 20;
    private static final int LIGHT_AND_DATA = 16;
    /** Sodium uses the low three bits of the material byte (mipmapping, alpha cut-off); the tag takes the other five. */
    private static final int MATERIAL_TAG_SHIFT = 16 + 3;

    private static final float[] MATRIX = new float[16];

    private SodiumBridge() {
    }

    /**
     * The tag for one vertex of a block model, to be or-ed into the vertex's light coordinate as Sodium is
     * about to write the quad out: it marks faces that look at the sky, and gives the vertices of plants
     * their bend weight. Zero while nothing is being tagged.
     *
     * @param sway   how the block takes the wind ({@link VegetationWind#classify}), or null for anything that is not a plant
     * @param up     whether the quad faces straight up
     * @param height height of the vertex within its block, as the model has it: 0 at the bottom, 1 at the top
     */
    public static int blockTag(VegetationWind.Sway sway, boolean up, float height) {
        if (!SodiumState.tagging()) {
            return 0;
        }
        if (sway != null) {
            SodiumState.taggedPlants = true;
        }
        return SodiumShaders.code(sway, up, height) << TAG_SHIFT;
    }

    /** The tag for a vertex of water, to be or-ed into its light coordinate. Zero while nothing is being tagged. */
    public static int waterTag() {
        if (!SodiumState.tagging()) {
            return 0;
        }
        SodiumState.taggedWater = true;
        return SodiumShaders.CODE_WATER << TAG_SHIFT;
    }

    /** Whether a quad with these corners is level and looks at the sky. */
    public static boolean facesUp(float x0, float y0, float z0, float x1, float y1, float z1, float x2, float y2, float z2, float y3) {
        if (Math.abs(y1 - y0) > 1e-4f || Math.abs(y2 - y0) > 1e-4f || Math.abs(y3 - y0) > 1e-4f) {
            return false;
        }
        return (z1 - z0) * (x2 - x0) - (x1 - x0) * (z2 - z0) > 0f;
    }

    /**
     * Writes the tags of a quad Sodium has just packed into the spare bits of its vertices.
     *
     * @param address    where the first of the quad's four vertices is
     * @param a,b,c,d    the light coordinates the vertices had, tags included
     */
    public static void writeTags(long address, int a, int b, int c, int d) {
        if (anyWater(a, b, c, d)) {
            // Where Sodium splits a translucent quad the corners it adds come without the tag. All of it is water.
            a = b = c = d = SodiumShaders.CODE_WATER << TAG_SHIFT;
        }
        writeTag(address, a);
        writeTag(address + STRIDE, b);
        writeTag(address + 2L * STRIDE, c);
        writeTag(address + 3L * STRIDE, d);
    }

    static boolean anyWater(int a, int b, int c, int d) {
        int water = SodiumShaders.CODE_WATER << TAG_SHIFT;
        return (a & TAG_MASK) == water || (b & TAG_MASK) == water || (c & TAG_MASK) == water || (d & TAG_MASK) == water;
    }

    private static void writeTag(long vertex, int light) {
        if ((light & TAG_MASK) != 0) {
            long data = vertex + LIGHT_AND_DATA;
            MemoryUtil.memPutInt(data, withTag(MemoryUtil.memGetInt(data), light));
        }
    }

    /** Sodium's packed light, material and section with the tag that rides on {@code light} added. */
    public static int withTag(int data, int light) {
        return data & ~(31 << MATERIAL_TAG_SHIFT) | (light & TAG_MASK) >>> TAG_SHIFT << MATERIAL_TAG_SHIFT;
    }

    /**
     * Called when Sodium has bound its terrain program for a pass: hands it this frame's values, the
     * same ones the mod's overrides of the vanilla terrain shaders get.
     */
    public static void feed(int program) {
        if (!SodiumState.ready()) {
            return;
        }
        set(program, "LWSway", VegetationWind.swayX, VegetationWind.swayZ, VegetationWind.swayStrength, VegetationWind.swaySeconds);
        set(program, "LWDrift", VegetationWind.gustX, VegetationWind.gustZ, 0f, 0f);
        set(program, "LWBend", VegetationWind.bendX, VegetationWind.bendY, VegetationWind.bendZ, VegetationWind.bendStrength);
        set(program, "LWSeason", VegetationWind.autumn, VegetationWind.winter, VegetationWind.spring, VegetationWind.lyingSnow);
        int camera = GL20C.glGetUniformLocation(program, "LWCamera");
        if (camera >= 0) {
            GL20C.glUniform3f(camera, VegetationWind.cameraX, VegetationWind.cameraY, VegetationWind.cameraZ);
        }

        WaterShading.Frame f = WaterShading.FRAME;
        boolean water = f.active && SodiumState.waterReady();
        // The alpha of LWSky is the shader's switch: 0 leaves water with Sodium's own look.
        set(program, "LWSky", f.skyR, f.skyG, f.skyB, water ? 1f : 0f);
        set(program, "LWWater", f.clock, f.driftX, f.driftZ, water ? f.height : 0f);
        if (!water) {
            return;
        }
        set(program, "LWWind", f.windX, f.windZ, f.windSpeed, f.seconds);
        set(program, "LWSun", f.sunX, f.sunY, f.sunZ, f.sunStrength);
        int sunColor = GL20C.glGetUniformLocation(program, "LWSunColor");
        if (sunColor >= 0) {
            GL20C.glUniform3f(sunColor, f.sunR, f.sunG, f.sunB);
        }
        set(program, "LWCloud", f.cloudCover, f.cloudHeight, f.cloudOriginX, f.cloudOriginZ);
        set(program, "LWCloudColor", f.cloudR, f.cloudG, f.cloudB, f.surf ? 1f : 0f);
        set(program, "LWOptions", f.reflectionSteps, f.caustics, f.rain, f.refraction);
        int screen = GL20C.glGetUniformLocation(program, "LWScreen");
        if (screen >= 0) {
            GL20C.glUniform2f(screen, f.pixelX, f.pixelY);
        }
        matrix(program, "LWViewProj", f.viewProj);
        matrix(program, "LWInvViewProj", f.invViewProj);
        matrix(program, "LWView", f.view);

        int active = GlStateManager._getActiveTexture();
        texture(program, "LWScene", UNIT_SCENE, f.sceneColor);
        texture(program, "LWDepth", UNIT_DEPTH, f.sceneDepth);
        texture(program, "LWNoise", UNIT_NOISE, f.noise);
        texture(program, "LWColumns", UNIT_COLUMNS, f.columns);
        RenderSystem.activeTexture(active);
    }

    private static void set(int program, String name, float a, float b, float c, float d) {
        int location = GL20C.glGetUniformLocation(program, name);
        if (location >= 0) {
            GL20C.glUniform4f(location, a, b, c, d);
        }
    }

    private static void matrix(int program, String name, Matrix4f value) {
        int location = GL20C.glGetUniformLocation(program, name);
        if (location >= 0) {
            GL20C.glUniformMatrix4fv(location, false, value.get(MATRIX));
        }
    }

    private static void texture(int program, String name, int unit, int id) {
        int location = GL20C.glGetUniformLocation(program, name);
        if (location < 0) {
            return;
        }
        RenderSystem.activeTexture(GL13C.GL_TEXTURE0 + unit);
        RenderSystem.bindTexture(id);
        GL20C.glUniform1i(location, unit);
    }
}
