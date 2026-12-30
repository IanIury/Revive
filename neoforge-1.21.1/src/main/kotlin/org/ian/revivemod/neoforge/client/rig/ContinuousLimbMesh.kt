package org.ian.revivemod.neoforge.client.rig

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Renders seamless 2-segment bendable humanoid limbs and torso using a single continuous
 * 3-ring vertex mesh (shared joint ring at knee/elbow/mid-spine) with exact Minecraft
 * skin (64x64) and armor (64x32) UVs, optional horizontal mirroring (vanilla left armor limbs),
 * ARGB color tinting (dyeable armor), Armor Trims sprite wrapping, and enchantment glint.
 *
 * P0 Optimized: uses reusable primitive `FloatArray(12)` ring buffers per render thread so
 * rendering limbs/torso/armor allocates **ZERO** `Vector3f` or `Ring` objects per frame!
 */
object ContinuousLimbMesh {
    private const val TEX_W = 64.0f
    private const val TEX_H = 64.0f
    private const val SCALE = 1.0f / 16.0f

    // Ring layout in FloatArray(12):
    // [0..2] = x0z0 (x,y,z), [3..5] = x1z0 (x,y,z), [6..8] = x1z1 (x,y,z), [9..11] = x0z1 (x,y,z)
    private const val C00 = 0
    private const val C10 = 3
    private const val C11 = 6
    private const val C01 = 9

    private class ScratchRings {
        val top = FloatArray(12)
        val mid = FloatArray(12)
        val bot = FloatArray(12)
    }

    private val scratchThreadLocal: ThreadLocal<ScratchRings> = ThreadLocal.withInitial(::ScratchRings)

    fun renderLimb(
        poseStack: PoseStack,
        consumer: VertexConsumer,
        packedLight: Int,
        packedOverlay: Int,
        x0: Float,
        yTop: Float,
        width: Float,
        u: Float,
        v: Float,
        bendAngle: Float,
        inflation: Float = 0f,
        texH: Float = TEX_H,
        mirror: Boolean = false,
        colorArgb: Int = -1,
        depth: Float = 4.0f,
        length: Float = 12.0f
    ) {
        val clampedBend = bendAngle.coerceIn(-2.25f, 2.25f)
        val halfDepth = depth * 0.5f
        val yMid = yTop + length * 0.5f
        val yBot = yTop + length

        val ix0 = x0 - inflation
        val ix1 = x0 + width + inflation
        val iz0 = -halfDepth - inflation
        val iz1 = halfDepth + inflation
        val iyTop = yTop - inflation
        val iyBot = yBot + inflation

        val scratch = scratchThreadLocal.get()
        fillFlatRing(scratch.top, ix0, ix1, iz0, iz1, iyTop)
        fillRotatedRingAroundX(scratch.mid, ix0, ix1, iz0, iz1, dy = 0f, pivotY = yMid, angle = clampedBend * 0.5f)
        fillRotatedRingAroundX(scratch.bot, ix0, ix1, iz0, iz1, dy = iyBot - yMid, pivotY = yMid, angle = clampedBend)

        emitContinuousBox(
            pose = poseStack.last(),
            consumer = consumer,
            packedLight = packedLight,
            packedOverlay = packedOverlay,
            top = scratch.top,
            mid = scratch.mid,
            bot = scratch.bot,
            u = u,
            v = v,
            w = width,
            d = depth,
            texH = texH,
            mirror = mirror,
            colorArgb = colorArgb
        )
    }

    fun renderTorso(
        poseStack: PoseStack,
        consumer: VertexConsumer,
        packedLight: Int,
        packedOverlay: Int,
        u: Float,
        v: Float,
        spineBend: Float,
        inflation: Float = 0f,
        texH: Float = TEX_H,
        colorArgb: Int = -1
    ) {
        val clampedBend = spineBend.coerceIn(-1.2f, 1.2f)
        val width = 8.0f
        val depth = 4.0f
        val yMid = -6.0f

        val ix0 = -4.0f - inflation
        val ix1 = 4.0f + inflation
        val iz0 = -2.0f - inflation
        val iz1 = 2.0f + inflation
        val iyTop = -12.0f - inflation
        val iyBot = 0.0f + inflation

        val scratch = scratchThreadLocal.get()
        fillRotatedRingAroundX(scratch.top, ix0, ix1, iz0, iz1, dy = iyTop - yMid, pivotY = yMid, angle = clampedBend)
        fillRotatedRingAroundX(scratch.mid, ix0, ix1, iz0, iz1, dy = 0f, pivotY = yMid, angle = clampedBend * 0.5f)
        fillFlatRing(scratch.bot, ix0, ix1, iz0, iz1, iyBot)

        emitContinuousBox(
            pose = poseStack.last(),
            consumer = consumer,
            packedLight = packedLight,
            packedOverlay = packedOverlay,
            top = scratch.top,
            mid = scratch.mid,
            bot = scratch.bot,
            u = u,
            v = v,
            w = width,
            d = depth,
            texH = texH,
            mirror = false,
            colorArgb = colorArgb
        )
    }

    private fun fillFlatRing(out: FloatArray, x0: Float, x1: Float, z0: Float, z1: Float, y: Float) {
        out[0] = x0; out[1] = y; out[2] = z0
        out[3] = x1; out[4] = y; out[5] = z0
        out[6] = x1; out[7] = y; out[8] = z1
        out[9] = x0; out[10] = y; out[11] = z1
    }

    private fun fillRotatedRingAroundX(
        out: FloatArray,
        x0: Float,
        x1: Float,
        z0: Float,
        z1: Float,
        dy: Float,
        pivotY: Float,
        angle: Float
    ) {
        val c = cos(angle)
        val s = sin(angle)

        val yZ0 = pivotY + dy * c - z0 * s
        val rz0 = dy * s + z0 * c
        val yZ1 = pivotY + dy * c - z1 * s
        val rz1 = dy * s + z1 * c

        out[0] = x0; out[1] = yZ0; out[2] = rz0
        out[3] = x1; out[4] = yZ0; out[5] = rz0
        out[6] = x1; out[7] = yZ1; out[8] = rz1
        out[9] = x0; out[10] = yZ1; out[11] = rz1
    }

    private fun emitContinuousBox(
        pose: PoseStack.Pose,
        consumer: VertexConsumer,
        packedLight: Int,
        packedOverlay: Int,
        top: FloatArray,
        mid: FloatArray,
        bot: FloatArray,
        u: Float,
        v: Float,
        w: Float,
        d: Float,
        texH: Float,
        mirror: Boolean,
        colorArgb: Int
    ) {
        val u0 = u
        val u1 = u + d
        val u2 = u + d + w
        val u3 = u + d + w + w
        val u4 = u + d + w + d
        val u5 = u + d + w + d + w

        val v0 = v
        val v1 = v + d
        val vMid = v + d + 6.0f
        val v2 = v + d + 12.0f

        val rightUA = if (mirror) u4 else u0
        val rightUB = if (mirror) u2 else u1
        val leftUA = if (mirror) u1 else u2
        val leftUB = if (mirror) u0 else u4
        val frontUA = if (mirror) u2 else u1
        val frontUB = if (mirror) u1 else u2
        val backUA = if (mirror) u5 else u4
        val backUB = if (mirror) u4 else u5
        val topUA = if (mirror) u2 else u1
        val topUB = if (mirror) u1 else u2
        val botUA = if (mirror) u3 else u2
        val botUB = if (mirror) u2 else u3

        // 1. TOP cap (upper segment only)
        emitQuad(pose, consumer, packedLight, packedOverlay, top, C11, top, C01, top, C00, top, C10, topUA, v0, topUB, v1, texH, colorArgb)

        // 2. BOTTOM cap (lower segment only)
        emitQuad(pose, consumer, packedLight, packedOverlay, bot, C10, bot, C00, bot, C01, bot, C11, botUA, v1, botUB, v0, texH, colorArgb)

        // 3-6. Upper 6px side faces
        emitQuad(pose, consumer, packedLight, packedOverlay, top, C00, top, C01, mid, C01, mid, C00, rightUA, v1, rightUB, vMid, texH, colorArgb)
        emitQuad(pose, consumer, packedLight, packedOverlay, top, C10, top, C00, mid, C00, mid, C10, frontUA, v1, frontUB, vMid, texH, colorArgb)
        emitQuad(pose, consumer, packedLight, packedOverlay, top, C11, top, C10, mid, C10, mid, C11, leftUA, v1, leftUB, vMid, texH, colorArgb)
        emitQuad(pose, consumer, packedLight, packedOverlay, top, C01, top, C11, mid, C11, mid, C01, backUA, v1, backUB, vMid, texH, colorArgb)

        // 7-10. Lower 6px side faces (sharing mid ring seamlessly)
        emitQuad(pose, consumer, packedLight, packedOverlay, mid, C00, mid, C01, bot, C01, bot, C00, rightUA, vMid, rightUB, v2, texH, colorArgb)
        emitQuad(pose, consumer, packedLight, packedOverlay, mid, C10, mid, C00, bot, C00, bot, C10, frontUA, vMid, frontUB, v2, texH, colorArgb)
        emitQuad(pose, consumer, packedLight, packedOverlay, mid, C11, mid, C10, bot, C10, bot, C11, leftUA, vMid, leftUB, v2, texH, colorArgb)
        emitQuad(pose, consumer, packedLight, packedOverlay, mid, C01, mid, C11, bot, C11, bot, C01, backUA, vMid, backUB, v2, texH, colorArgb)
    }

    private fun emitQuad(
        pose: PoseStack.Pose,
        consumer: VertexConsumer,
        packedLight: Int,
        packedOverlay: Int,
        r0: FloatArray, i0: Int,
        r1: FloatArray, i1: Int,
        r2: FloatArray, i2: Int,
        r3: FloatArray, i3: Int,
        uA: Float,
        vA: Float,
        uB: Float,
        vB: Float,
        texH: Float,
        colorArgb: Int
    ) {
        val p0x = r0[i0]; val p0y = r0[i0 + 1]; val p0z = r0[i0 + 2]
        val p1x = r1[i1]; val p1y = r1[i1 + 1]; val p1z = r1[i1 + 2]
        val p2x = r2[i2]; val p2y = r2[i2 + 1]; val p2z = r2[i2 + 2]
        val p3x = r3[i3]; val p3y = r3[i3 + 1]; val p3z = r3[i3 + 2]

        val e1x = p1x - p0x
        val e1y = p1y - p0y
        val e1z = p1z - p0z
        val e2x = p2x - p0x
        val e2y = p2y - p0y
        val e2z = p2z - p0z

        var nx = e1y * e2z - e1z * e2y
        var ny = e1z * e2x - e1x * e2z
        var nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-6f) {
            nx /= len
            ny /= len
            nz /= len
        } else {
            nx = 0f
            ny = 1f
            nz = 0f
        }

        val tuA = uA / TEX_W
        val tuB = uB / TEX_W
        val tvA = vA / texH
        val tvB = vB / texH

        val a = (colorArgb ushr 24) and 0xFF
        val r = (colorArgb ushr 16) and 0xFF
        val g = (colorArgb ushr 8) and 0xFF
        val b = colorArgb and 0xFF

        emitVertex(pose, consumer, p0x, p0y, p0z, tuB, tvA, packedLight, packedOverlay, nx, ny, nz, r, g, b, a)
        emitVertex(pose, consumer, p1x, p1y, p1z, tuA, tvA, packedLight, packedOverlay, nx, ny, nz, r, g, b, a)
        emitVertex(pose, consumer, p2x, p2y, p2z, tuA, tvB, packedLight, packedOverlay, nx, ny, nz, r, g, b, a)
        emitVertex(pose, consumer, p3x, p3y, p3z, tuB, tvB, packedLight, packedOverlay, nx, ny, nz, r, g, b, a)
    }

    private fun emitVertex(
        pose: PoseStack.Pose,
        consumer: VertexConsumer,
        px: Float,
        py: Float,
        pz: Float,
        u: Float,
        v: Float,
        packedLight: Int,
        packedOverlay: Int,
        nx: Float,
        ny: Float,
        nz: Float,
        r: Int,
        g: Int,
        b: Int,
        a: Int
    ) {
        consumer
            .addVertex(pose, px * SCALE, py * SCALE, pz * SCALE)
            .setColor(r, g, b, a)
            .setUv(u, v)
            .setOverlay(packedOverlay)
            .setLight(packedLight)
            .setNormal(pose, nx, ny, nz)
    }
}
