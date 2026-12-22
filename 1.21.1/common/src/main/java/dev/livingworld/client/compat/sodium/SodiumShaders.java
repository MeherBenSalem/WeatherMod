package dev.livingworld.client.compat.sodium;

import dev.livingworld.LivingWorld;
import dev.livingworld.client.render.VegetationWind;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Patches the source of Sodium's terrain shader (Sodium 0.6 to 0.8) as it is loaded, so that it does what the
 * mod's overrides of the vanilla terrain shaders do: sway vegetation, recolour foliage with the season
 * and shade water. Plain string work with no reference to Sodium's classes, so it can be unit-tested.
 *
 * <p>The patch is anchored on a handful of lines of Sodium's shader. If any of them is missing from a
 * stage, that stage is returned untouched; the vertex stage alone is still useful (sway and seasons),
 * the fragment stage alone is harmless.
 *
 * <p>How vertices are told apart: Sodium's vertex has no spare attribute, but one of its bytes, the material,
 * only uses its low three bits. The mod writes a five-bit code into the rest (see {@code SodiumBridge}):
 *
 * <pre>
 *   0        nothing special
 *   1        a face that looks at the sky (where snow settles)
 *   2        water
 *   4, 5     leaves, moving as a whole (5 = the face looks at the sky)
 *   6, 7     hanging plants, moving as a whole but less
 *   8, 9     cane and bamboo, less again
 *   10..31   rooted plants, by how far along the plant the vertex is
 * </pre>
 */
public final class SodiumShaders {
    static final int CODE_UP = 1, CODE_WATER = 2, CODE_LEAVES = 4, CODE_HANGING = 6, CODE_CANE = 8, CODE_ROOTED = 10;
    private static final int ROOTED_STEPS = 21;

    static final String VERTEX = "blocks/block_layer_opaque.vsh";
    static final String FRAGMENT = "blocks/block_layer_opaque.fsh";

    // ---- the lines of Sodium's shader the patch hangs on -------------------------------------------
    private static final String V_IMPORTS = "#import <sodium:include/chunk_matrices.glsl>";
    private static final String V_ATTRIBUTE = "#import <sodium:include/chunk_vertex.glsl>";
    private static final String V_INIT = "    _vert_init();";
    private static final String V_POSITION = "    vec3 position = _vert_position + translation;";
    private static final String V_COLOR = "    v_Color = _vert_color * texture(u_LightTex, _vert_tex_light_coord);";
    private static final String F_SAMPLER = "uniform sampler2D u_BlockTex;";
    /** Where the block texture is read; what the colour is called differs between versions of Sodium. */
    private static final Pattern F_TEXEL = Pattern.compile("(?m)^    vec4 (\\w+) = texture\\(u_BlockTex, v_TexCoord, \\w+\\);\\n");

    /** Where the files the patch imports are, in the mod's own jar. */
    private static final String OWN_NAMESPACE = "minecraft", OWN_PREFIX = "include/lw_";

    private static final String V_DECLARATIONS = """

            // ---- Living World: vegetation sway, seasonal foliage, water (see SodiumShaders) ----
            #import <minecraft:include/lw_water.glsl>
            uniform vec4 LWSway;
            uniform vec4 LWDrift;
            uniform vec4 LWBend;
            uniform vec4 LWSeason;
            uniform vec3 LWCamera;
            uniform vec4 LWWater;
            uniform vec4 LWWind;
            #import <minecraft:include/lw_foliage.glsl>
            out float v_LWWater;
            out float v_LWSky;
            out vec3 v_LWRel;
            out vec3 v_LWWorld;
            out vec3 v_LWTint;
            out vec3 v_LWLight;
            """;

    private static final String V_TAG = """

                // Living World: the upper five bits of the material byte carry a code (see SodiumShaders.java).
                uint lwCode = (a_LightAndData[2] >> 3u) & 31u;
                bool lwWhole = lwCode >= 4u && lwCode <= 9u;
                bool lwLeaf = lwCode == 4u || lwCode == 5u;
                float lwUp = lwCode == 1u || lwCode == 5u || lwCode == 7u || lwCode == 9u ? 1.0 : 0.0;
                float lwWeight = lwCode >= 10u ? float(lwCode - 10u) / 21.0
                        : !lwWhole ? 0.0 : lwLeaf ? 1.0 : lwCode < 8u ? 0.8 : 0.5;
                float lwOpen = clamp(_vert_tex_light_coord.y * 256.0 / 240.0, 0.0, 1.0);
            """;

    private static final String V_MOVE = """

                // Living World: vegetation moves with the wind, and the water's surface rides a slow swell.
                vec3 lwWorldPos = position + LWCamera;
                v_LWWater = 0.0;
                if (lwWeight > 0.0) {
                    lwSway(position, lwWorldPos, lwWhole ? 1 : 0, lwWeight);
                } else if (lwCode == 2u) {
                    v_LWWater = 1.0;
                    if (LWWater.w > 0.001) {
                        // Only the surface moves: the bottom of a water block, and water with more water above
                        // it, sit on whole block heights and stay put so nothing ever opens a gap.
                        float lwHeight = fract(_vert_position.y);
                        float lwSurface = step(0.05, lwHeight) * step(lwHeight, 0.95);
                        position.y += lwSwell(lwWorldPos.xz, LWWater.x) * 0.03 * LWWater.w * (0.45 + 0.9 * min(LWWind.z, 1.4))
                                * (0.35 + 0.65 * lwOpen) * lwSurface;
                    }
                }
            """;

    private static final String V_SHADE = """
                // Living World: a biome tint is green-dominant; it follows the season. Everything else is left alone.
                vec4 lwTinted = _vert_color;
                if (dot(LWSeason, vec4(1.0)) > 0.001 && lwTinted.g > 0.03 && lwTinted.r < lwTinted.g * 0.93 && lwTinted.b < lwTinted.g * 0.93) {
                    lwTinted.rgb = clamp(lwSeasonal(lwTinted.rgb, lwLeaf, lwWorldPos, lwUp), 0.0, 2.0);
                }
                vec4 lwLit = texture(u_LightTex, _vert_tex_light_coord);
                v_Color = lwTinted * lwLit;
                v_LWSky = lwOpen;
                v_LWRel = position;
                v_LWWorld = lwWorldPos;
                v_LWTint = _vert_color.rgb;
                v_LWLight = lwLit.rgb;
            """;

    private static final String F_DECLARATIONS = """

            // ---- Living World: water (see SodiumShaders) ----
            #import <minecraft:include/lw_water.glsl>
            #import <minecraft:include/lw_sky.glsl>
            uniform sampler2D LWScene;
            uniform sampler2D LWDepth;
            uniform sampler2D LWNoise;
            uniform sampler2D LWColumns;
            uniform vec4 LWWater;
            uniform vec4 LWWind;
            uniform vec4 LWSun;
            uniform vec3 LWSunColor;
            uniform vec4 LWSky;
            uniform vec4 LWCloud;
            uniform vec4 LWCloudColor;
            uniform mat4 LWInvViewProj;
            uniform mat4 LWViewProj;
            uniform mat4 LWView;
            uniform vec2 LWScreen;
            uniform vec4 LWOptions;
            in float v_LWWater;
            in float v_LWSky;
            in vec3 v_LWRel;
            in vec3 v_LWWorld;
            in vec3 v_LWTint;
            in vec3 v_LWLight;
            #import <minecraft:include/lw_water_surface.glsl>
            """;

    private static final String F_WATER = """
                // Living World: water is shaded as water (LWSky.a is 0 when the option is off).
                if (v_LWWater > 0.5 && LWSky.a > 0.5) {
                    float lwStreaks = dot(@TEXEL@.rgb, vec3(0.3333));
                    vec4 lwShaded = lwShadeWater(v_LWRel, v_LWWorld, v_LWSky, v_LWTint, v_LWLight, u_FogColor.rgb, lwStreaks, mat3(LWView));
                    fragColor = _linearFog(lwShaded, v_FragDistance, u_FogColor, u_FogStart, u_FogEnd);
                    return;
                }

            """;

    private SodiumShaders() {
    }

    /** The code for one vertex of a block model. See the table at the top. */
    static int code(VegetationWind.Sway sway, boolean up, float height) {
        int face = up ? CODE_UP : 0;
        if (sway == null) {
            return face;
        }
        if (sway.kind() == 1) {
            return (sway.base() > 0.9f ? CODE_LEAVES : sway.base() > 0.65f ? CODE_HANGING : CODE_CANE) + face;
        }
        float weight = Math.max(0f, Math.min(1f, sway.base() + height * sway.span()));
        return CODE_ROOTED + Math.round(weight * ROOTED_STEPS);
    }

    /** The text of one of the mod's own include files, or null for any other shader file. */
    public static String ownInclude(String namespace, String path) {
        if (!OWN_NAMESPACE.equals(namespace) || !path.startsWith(OWN_PREFIX)) {
            return null;
        }
        try (InputStream in = SodiumShaders.class.getResourceAsStream("/assets/" + namespace + "/shaders/" + path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Returns the patched source of one of Sodium's shader files, or the source unchanged if it is not
     * one the mod patches or does not look the way the patch expects.
     */
    public static String patch(String namespace, String path, String source) {
        if (source == null || !"sodium".equals(namespace)) {
            return source;
        }
        if (VERTEX.equals(path)) {
            String patched = patchVertex(source);
            if (patched == null) {
                giveUp(path);
                return source;
            }
            SodiumState.vertexPatched = true;
            return patched;
        }
        if (FRAGMENT.equals(path)) {
            String patched = patchFragment(source);
            if (patched == null) {
                LivingWorld.LOGGER.warn("Sodium's {} does not look as expected; water keeps Sodium's look", path);
                return source;
            }
            SodiumState.fragmentPatched = true;
            return patched;
        }
        return source;
    }

    private static void giveUp(String path) {
        if (!SodiumState.gaveUp) {
            SodiumState.gaveUp = true;
            LivingWorld.LOGGER.warn("Sodium's {} does not look as expected (a version this mod does not know); "
                    + "water shading, vegetation sway and seasonal foliage stay off under Sodium", path);
        }
    }

    /** The vertex stage with the mod's code added, or null if an anchor is missing. */
    public static String patchVertex(String source) {
        String s = source.replace("\r\n", "\n");
        if (!once(s, V_IMPORTS) || !once(s, V_ATTRIBUTE) || !once(s, V_INIT) || !once(s, V_POSITION) || !once(s, V_COLOR + "\n")) {
            return null;
        }
        s = s.replace(V_IMPORTS, V_IMPORTS + V_DECLARATIONS);
        s = s.replace(V_INIT, V_INIT + V_TAG);
        s = s.replace(V_POSITION, V_POSITION + V_MOVE);
        s = s.replace(V_COLOR + "\n", V_SHADE);
        return s;
    }

    /** The fragment stage with the water branch added, or null if an anchor is missing. */
    public static String patchFragment(String source) {
        String s = source.replace("\r\n", "\n");
        Matcher texel = F_TEXEL.matcher(s);
        if (!once(s, F_SAMPLER) || !texel.find()) {
            return null;
        }
        String colour = texel.group(1);
        int read = texel.end();
        if (texel.find()) {
            return null;
        }
        // The water branch goes in once the texture is read, ahead of where Sodium applies the vertex colour.
        s = s.substring(0, read) + F_WATER.replace("@TEXEL@", colour) + s.substring(read);
        int lineEnd = s.indexOf('\n', s.indexOf(F_SAMPLER));
        return s.substring(0, lineEnd + 1) + F_DECLARATIONS + s.substring(lineEnd + 1);
    }

    private static boolean once(String s, String needle) {
        int first = s.indexOf(needle);
        return first >= 0 && s.indexOf(needle, first + 1) < 0;
    }
}
