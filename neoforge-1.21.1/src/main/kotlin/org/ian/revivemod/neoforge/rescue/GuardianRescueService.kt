package org.ian.revivemod.neoforge.rescue

import com.mojang.authlib.GameProfile
import net.minecraft.Util
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.levelgen.Heightmap
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.rescue.GuardianRescueLogic
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.entity.GuardianRescuerEntity
import org.ian.revivemod.neoforge.entity.ReviveEntities
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Phase 7.8: Server orchestrator for `/revivemod sendhelp <targetPlayer> [skinNick]` ("Guardian Angel").
 * Scans firm-ground spawn candidates in `[8, 16]` blocks, picks the best out-of-FOV position via
 * pure Kotlin [GuardianRescueLogic.selectBestSpawnPoint], resolves optional skin asynchronously,
 * and spawns [GuardianRescuerEntity].
 */
object GuardianRescueService {

    fun spawnGuardianFor(
        target: ServerPlayer,
        skinNick: String? = null,
        showNametag: Boolean = true
    ): GuardianRescuerEntity? {
        val state = target.getReviveState()
        if (!target.isAlive || target.isSpectator || !state.isDowned) return null

        val level = target.serverLevel()
        val candidates = collectValidSpawnCandidates(level, target)
        val playerPos = Vec3d(target.x, target.y, target.z)
        val playerLook = Vec3d(target.lookAngle.x, target.lookAngle.y, target.lookAngle.z)

        val chosen = GuardianRescueLogic.selectBestSpawnPoint(playerPos, playerLook, candidates)
            ?: findEmergencyCloseSpot(level, target)

        val guardian = GuardianRescuerEntity(ReviveEntities.GUARDIAN_RESCUER.get(), level)
        guardian.targetPlayerUuid = target.uuid
        guardian.showNametag = showNametag && !skinNick.isNullOrBlank()
        guardian.setPos(chosen.x, chosen.y, chosen.z)
        val yawToTarget = Vec3d(target.x - chosen.x, 0.0, target.z - chosen.z).toYawDegrees().toFloat()
        guardian.yRot = yawToTarget
        guardian.yBodyRot = yawToTarget
        guardian.yHeadRot = yawToTarget

        if (!skinNick.isNullOrBlank()) {
            applySkinAsync(target.server, guardian, skinNick.trim().take(32))
        }

        if (!level.addFreshEntity(guardian)) return null
        level.sendParticles(ParticleTypes.POOF, chosen.x, chosen.y + 0.9, chosen.z, 10, 0.25, 0.45, 0.25, 0.02)
        return guardian
    }

    private fun applySkinAsync(
        server: net.minecraft.server.MinecraftServer,
        guardian: GuardianRescuerEntity,
        nick: String
    ) {
        guardian.skinName = nick
        val online = server.playerList.getPlayerByName(nick)
        if (online != null) {
            guardian.setSkinGameProfile(online.gameProfile)
            return
        }
        val fallbackUuid = UUID.nameUUIDFromBytes("OfflinePlayer:$nick".toByteArray(Charsets.UTF_8))
        val initialProfile = GameProfile(fallbackUuid, nick)
        guardian.setSkinGameProfile(initialProfile)
        Util.backgroundExecutor().execute {
            val cached = try {
                server.profileCache?.get(nick)?.orElse(null)
            } catch (_: Throwable) {
                null
            }
            val profile = cached ?: initialProfile
            val filled = try {
                server.sessionService.fetchProfile(profile.id, true)?.profile() ?: profile
            } catch (_: Throwable) {
                profile
            }
            server.execute {
                if (guardian.isAlive && !guardian.isRemoved) {
                    guardian.setSkinGameProfile(filled)
                }
            }
        }
    }

    private fun collectValidSpawnCandidates(level: ServerLevel, target: ServerPlayer): List<Vec3d> {
        val out = ArrayList<Vec3d>(64)
        val radii = doubleArrayOf(9.0, 11.5, 14.0, 15.5)
        val angles = 16
        val baseY = target.blockY

        for (r in radii) {
            for (i in 0 until angles) {
                val theta = (i.toDouble() / angles.toDouble()) * 2.0 * PI
                val cx = target.x + cos(theta) * r
                val cz = target.z + sin(theta) * r
                val bx = kotlin.math.floor(cx).toInt()
                val bz = kotlin.math.floor(cz).toInt()
                if (!level.isLoaded(BlockPos(bx, baseY, bz))) continue

                // Search local vertical column (±5 blocks around player Y) first so caves/indoors work cleanly!
                var foundY: Int? = null
                for (dy in 0..5) {
                    if (isValidStandPos(level, bx, baseY + dy, bz)) {
                        foundY = baseY + dy
                        break
                    }
                    if (dy > 0 && isValidStandPos(level, bx, baseY - dy, bz)) {
                        foundY = baseY - dy
                        break
                    }
                }
                if (foundY == null) {
                    val surfY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz)
                    if (kotlin.math.abs(surfY - baseY) <= 10 && isValidStandPos(level, bx, surfY, bz)) {
                        foundY = surfY
                    }
                }
                if (foundY != null) {
                    out.add(Vec3d(bx + 0.5, foundY.toDouble(), bz + 0.5))
                }
            }
        }
        return out
    }

    private fun findEmergencyCloseSpot(level: ServerLevel, target: ServerPlayer): Vec3d {
        val bx = target.blockX
        val by = target.blockY
        val bz = target.blockZ
        for (r in 2..6) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    if (isValidStandPos(level, bx + dx, by, bz + dz)) {
                        return Vec3d(bx + dx + 0.5, by.toDouble(), bz + dz + 0.5)
                    }
                }
            }
        }
        return Vec3d(target.x, target.y, target.z)
    }

    private fun isValidStandPos(level: ServerLevel, bx: Int, by: Int, bz: Int): Boolean {
        val belowPos = BlockPos(bx, by - 1, bz)
        val feetPos = BlockPos(bx, by, bz)
        val headPos = BlockPos(bx, by + 1, bz)
        val below = level.getBlockState(belowPos)
        val feet = level.getBlockState(feetPos)
        val head = level.getBlockState(headPos)
        return !below.isAir &&
            !below.getCollisionShape(level, belowPos).isEmpty &&
            below.fluidState.isEmpty &&
            feet.getCollisionShape(level, feetPos).isEmpty &&
            feet.fluidState.isEmpty &&
            head.getCollisionShape(level, headPos).isEmpty
    }
}
