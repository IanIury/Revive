package org.ian.revivemod.common.forensics

import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.trauma.BodyRegion
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Technical forensic weapon / damage classification used in autopsy reports and anonymous RP chat timelines.
 *
 * - [leavesSkeletalEvidence]: true for bone-affecting trauma (fractures, blunt force, blasts, heavy axe notches,
 *   lodged piercing projectiles) that remains readable even at 75%..100% Skeleton decomposition.
 * - [degradedSoftTissueVague]: true for soft-tissue causes (poison, burns, arcane, unarmed) that degrade
 *   to vague/inconclusive once decomposition passes 50%.
 */
enum class ForensicWeaponClass(
    val serializedName: String,
    val langKey: String,
    val leavesSkeletalEvidence: Boolean,
    val degradedSoftTissueVague: Boolean
) {
    BLADED_SWORD("bladed_sword", "revivemod.forensic.weapon.bladed_sword", leavesSkeletalEvidence = false, degradedSoftTissueVague = false),
    BLADED_AXE("bladed_axe", "revivemod.forensic.weapon.bladed_axe", leavesSkeletalEvidence = true, degradedSoftTissueVague = false),
    BLUNT_IMPACT("blunt_impact", "revivemod.forensic.weapon.blunt_impact", leavesSkeletalEvidence = true, degradedSoftTissueVague = false),
    PIERCING_PROJECTILE("piercing_projectile", "revivemod.forensic.weapon.piercing_projectile", leavesSkeletalEvidence = true, degradedSoftTissueVague = false),
    EXPLOSIVE_BLAST("explosive_blast", "revivemod.forensic.weapon.explosive_blast", leavesSkeletalEvidence = true, degradedSoftTissueVague = false),
    THERMAL_BURN("thermal_burn", "revivemod.forensic.weapon.thermal_burn", leavesSkeletalEvidence = false, degradedSoftTissueVague = true),
    TOXIC_POISON("toxic_poison", "revivemod.forensic.weapon.toxic_poison", leavesSkeletalEvidence = false, degradedSoftTissueVague = true),
    FALL_IMPACT("fall_impact", "revivemod.forensic.weapon.fall_impact", leavesSkeletalEvidence = true, degradedSoftTissueVague = false),
    MAGIC_ARCANE("magic_arcane", "revivemod.forensic.weapon.magic_arcane", leavesSkeletalEvidence = false, degradedSoftTissueVague = true),
    UNARMED("unarmed", "revivemod.forensic.weapon.unarmed", leavesSkeletalEvidence = false, degradedSoftTissueVague = true),
    UNKNOWN("unknown", "revivemod.forensic.weapon.unknown", leavesSkeletalEvidence = false, degradedSoftTissueVague = true);

    companion object {
        fun fromName(name: String): ForensicWeaponClass? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Controls how much forensic identity/detail is shown in chat broadcasts or corpse autopsies.
 */
enum class ForensicDetailLevel(val serializedName: String) {
    /** Full actor names + forensic weapon classification. */
    FULL("full"),

    /** Masks player names with `"?"` and exposes technical forensic classifications only (RP mystery!). */
    FORENSIC_ANONYMOUS("forensic_anonymous"),

    /** Hides forensic details completely. */
    NONE("none");

    companion object {
        fun fromName(name: String): ForensicDetailLevel? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Controls which server audience receives downed chat alerts or timeline hover tooltips.
 */
enum class ChatAudience(val serializedName: String) {
    ALL("all"),
    ADMINS_ONLY("admins_only"),
    NONE("none");

    fun allows(isAdmin: Boolean): Boolean = when (this) {
        ALL -> true
        ADMINS_ONLY -> isAdmin
        NONE -> false
    }

    companion object {
        fun fromName(name: String): ChatAudience? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Represents a projectile (e.g. arrow/trident) lodged into a specific body bone of a downed player or corpse.
 * Rendered directly in the matching articulated bone's `PoseStack` so arrows follow limbs & death posture!
 */
data class EmbeddedProjectile(
    val region: BodyRegion,
    val offsetX: Float,
    val offsetY: Float,
    val offsetZ: Float,
    val pitchDeg: Float,
    val yawDeg: Float,
    val projectileId: String = "minecraft:arrow"
) {
    companion object {
        const val MAX_EMBEDDED_PER_BODY: Int = 6
    }
}

/**
 * Single recorded forensic incident event during a player's downed -> worsened -> death lifecycle.
 */
data class ForensicEventRecord(
    val stageKey: String,
    val actorName: String? = null,
    val actorIsPlayer: Boolean = false,
    val weaponClass: ForensicWeaponClass = ForensicWeaponClass.UNKNOWN,
    val bodyRegion: BodyRegion = BodyRegion.TORSO,
    val specialMarker: String? = null,
    val customNotes: List<String> = emptyList(),
    /** Optional custom cause identifier (e.g. `"magicmod:soul_drain"`) supplied by an external addon. */
    val customCauseId: String? = null,
    /** Optional localization key rendered in autopsy reports when [customCauseId] is set. */
    val customCauseLangKey: String? = null
)

enum class AutopsyDegradationTier {
    /** `0%..49%`: full readable report within configured [ForensicDetailLevel]. */
    INTACT,

    /** `50%..74%`: soft-tissue causes become vague/inconclusive; major/structural wounds abbreviated. */
    MODERATELY_DEGRADED,

    /** `75%..100%` (Skeleton): only skeletal/structural evidence & lodged projectiles remain readable. */
    SKELETAL_ONLY
}

data class AutopsyTimelineEntry(
    val stageKey: String,
    val weaponClass: ForensicWeaponClass,
    val actorDisplay: String?,
    val bodyRegion: BodyRegion,
    val specialMarker: String?,
    val degraded: Boolean,
    val inconclusive: Boolean,
    val customNotes: List<String> = emptyList(),
    val customCauseId: String? = null,
    val customCauseLangKey: String? = null
)

/**
 * Structured, degradation-aware autopsy report produced by [AutopsyReportBuilder].
 */
data class AutopsyReport(
    val visible: Boolean,
    val decompositionPercent: Int,
    val degradationTier: AutopsyDegradationTier,
    val detailLevel: ForensicDetailLevel,
    val primaryWeaponClass: ForensicWeaponClass,
    val primaryInconclusive: Boolean,
    val primaryDegraded: Boolean,
    val killerDisplay: String?,
    val embeddedArrowCount: Int,
    val timeline: List<AutopsyTimelineEntry>,
    val extraEvidence: List<String> = emptyList(),
    val primaryCustomCauseId: String? = null,
    val primaryCustomCauseLangKey: String? = null,
    /** Phase 7.5A: True when victim's Dog Tag preserved victim identity even at >= 75% skeletal decomposition. */
    val dogTagPreservedIdentity: Boolean = false
) {
    companion object {
        val HIDDEN = AutopsyReport(
            visible = false,
            decompositionPercent = 0,
            degradationTier = AutopsyDegradationTier.INTACT,
            detailLevel = ForensicDetailLevel.NONE,
            primaryWeaponClass = ForensicWeaponClass.UNKNOWN,
            primaryInconclusive = true,
            primaryDegraded = false,
            killerDisplay = null,
            embeddedArrowCount = 0,
            timeline = emptyList(),
            extraEvidence = emptyList()
        )
    }
}

/**
 * Pure Kotlin registry allowing future Investigation/Forensics addons to inject custom
 * extra evidence lines into [AutopsyReportBuilder] without coupling to Minecraft classes.
 */
object CommonForensicsRegistry {
    fun interface EvidenceContributor {
        fun collectEvidence(
            events: List<ForensicEventRecord>,
            decompositionProgress: Double,
            detailLevel: ForensicDetailLevel
        ): List<String>
    }

    private val contributors = CopyOnWriteArrayList<EvidenceContributor>()

    fun registerContributor(contributor: EvidenceContributor) {
        if (contributor !in contributors) {
            contributors.add(contributor)
        }
    }

    fun unregisterContributor(contributor: EvidenceContributor) {
        contributors.remove(contributor)
    }

    fun clearContributors() {
        contributors.clear()
    }

    fun collectExtraEvidence(
        events: List<ForensicEventRecord>,
        decompositionProgress: Double,
        detailLevel: ForensicDetailLevel
    ): List<String> {
        if (detailLevel == ForensicDetailLevel.NONE || contributors.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        for (c in contributors) {
            out.addAll(c.collectEvidence(events, decompositionProgress, detailLevel))
        }
        return out
    }
}

/**
 * Pure Kotlin autopsy report generator with realistic progressive degradation:
 * - `0%..49%` (`INTACT`): full report obeying [ForensicDetailLevel] (`FULL` vs `FORENSIC_ANONYMOUS` masking players with `"?"`).
 * - `50%..74%` (`MODERATELY_DEGRADED`): soft-tissue causes (`TOXIC_POISON`, `THERMAL_BURN`, `MAGIC_ARCANE`, `UNARMED`)
 *   become vague/inconclusive; major wounds & primary weapons remain readable in abbreviated form.
 * - `75%..100%` (`SKELETAL_ONLY`): ONLY skeletal/structural trauma (fractures, blunt impact, explosions, heavy axe notches,
 *   lodged piercing projectiles) remains readable; all other causes resolve as inconclusive due to advanced decomposition!
 */
object AutopsyReportBuilder {
    const val ANONYMOUS_MASK: String = "?"
    const val MODERATE_DEGRADATION_THRESHOLD: Double = 0.50
    const val SKELETAL_ONLY_THRESHOLD: Double = 0.75

    fun resolveDegradationTier(decompositionProgress: Double): AutopsyDegradationTier {
        val p = decompositionProgress.coerceIn(0.0, 1.0)
        return when {
            p < MODERATE_DEGRADATION_THRESHOLD -> AutopsyDegradationTier.INTACT
            p < SKELETAL_ONLY_THRESHOLD -> AutopsyDegradationTier.MODERATELY_DEGRADED
            else -> AutopsyDegradationTier.SKELETAL_ONLY
        }
    }

    /**
     * Formats an actor display string for chat or autopsy under [detailLevel]:
     * - `FULL`: returns raw actor name
     * - `FORENSIC_ANONYMOUS`: masks player names as `"?"` (non-player environmental/mob causes remain visible or masked cleanly)
     * - `NONE`: returns `null`
     */
    fun formatActorForDetailLevel(
        actorName: String?,
        actorIsPlayer: Boolean,
        detailLevel: ForensicDetailLevel
    ): String? {
        if (actorName.isNullOrBlank()) return null
        return when (detailLevel) {
            ForensicDetailLevel.FULL -> actorName
            ForensicDetailLevel.FORENSIC_ANONYMOUS -> if (actorIsPlayer) ANONYMOUS_MASK else actorName
            ForensicDetailLevel.NONE -> null
        }
    }

    fun build(
        events: List<ForensicEventRecord>,
        fallbackPrimaryWeapon: ForensicWeaponClass = ForensicWeaponClass.UNKNOWN,
        fallbackIncidentLog: DownedIncidentLog = DownedIncidentLog.EMPTY,
        decompositionProgress: Double = 0.0,
        detailLevel: ForensicDetailLevel = ForensicDetailLevel.FULL,
        embeddedArrows: List<EmbeddedProjectile> = emptyList(),
        externalExtraEvidence: List<String> = emptyList(),
        hasDogTag: Boolean = false
    ): AutopsyReport {
        if (detailLevel == ForensicDetailLevel.NONE) {
            return AutopsyReport.HIDDEN
        }

        val clampedProgress = decompositionProgress.coerceIn(0.0, 1.0)
        val percent = (clampedProgress * 100.0).toInt().coerceIn(0, 100)
        val tier = resolveDegradationTier(clampedProgress)

        val effectiveEvents = if (events.isNotEmpty()) {
            events
        } else {
            synthesizeEventsFromLegacyLog(fallbackIncidentLog, fallbackPrimaryWeapon)
        }

        val resolvedTimeline = effectiveEvents.map { ev ->
            evaluateEventUnderDegradation(ev, tier, detailLevel, hasEmbeddedArrows = embeddedArrows.isNotEmpty())
        }

        // Primary weapon/cause comes from the most severe/final non-marker event (or fallbackPrimaryWeapon)
        val primaryEvent = effectiveEvents.lastOrNull {
            it.specialMarker == null && (
                it.weaponClass != ForensicWeaponClass.UNKNOWN ||
                    !it.customCauseId.isNullOrBlank() ||
                    !it.customCauseLangKey.isNullOrBlank()
                )
        } ?: effectiveEvents.lastOrNull { it.specialMarker == null }
        val rawPrimaryWeapon = when {
            primaryEvent != null && primaryEvent.weaponClass != ForensicWeaponClass.UNKNOWN -> primaryEvent.weaponClass
            fallbackPrimaryWeapon != ForensicWeaponClass.UNKNOWN -> fallbackPrimaryWeapon
            embeddedArrows.isNotEmpty() -> ForensicWeaponClass.PIERCING_PROJECTILE
            else -> ForensicWeaponClass.UNKNOWN
        }
        val rawPrimaryCustomId = primaryEvent?.customCauseId?.takeIf { it.isNotBlank() }
        val rawPrimaryCustomKey = primaryEvent?.customCauseLangKey?.takeIf { it.isNotBlank() }
        val hasPrimaryCustom = rawPrimaryCustomId != null || rawPrimaryCustomKey != null

        val primaryInconclusive = isCauseInconclusiveAtTier(
            weapon = rawPrimaryWeapon,
            hasCustomCause = hasPrimaryCustom,
            tier = tier,
            hasEmbeddedArrows = embeddedArrows.isNotEmpty()
        )
        val primaryDegraded = tier != AutopsyDegradationTier.INTACT && !primaryInconclusive

        val killerEvent = effectiveEvents.lastOrNull { !it.actorName.isNullOrBlank() && it.specialMarker == null }
        val killerDisplay = when {
            // At SKELETAL_ONLY (75%+), soft identity cues are gone; only structural cause remains!
            tier == AutopsyDegradationTier.SKELETAL_ONLY -> null
            // At MODERATELY_DEGRADED (50..74%), if primary cause itself degraded to inconclusive, identity is lost
            tier == AutopsyDegradationTier.MODERATELY_DEGRADED && primaryInconclusive -> null
            killerEvent != null -> formatActorForDetailLevel(killerEvent.actorName, killerEvent.actorIsPlayer, detailLevel)
            else -> {
                val legacy = fallbackIncidentLog.resolveFinalCulprit()
                if (legacy != null && detailLevel == ForensicDetailLevel.FULL) legacy
                else if (legacy != null && detailLevel == ForensicDetailLevel.FORENSIC_ANONYMOUS) ANONYMOUS_MASK
                else null
            }
        }

        val extra = mutableListOf<String>()
        extra.addAll(CommonForensicsRegistry.collectExtraEvidence(effectiveEvents, clampedProgress, detailLevel))
        extra.addAll(externalExtraEvidence)

        return AutopsyReport(
            visible = true,
            decompositionPercent = percent,
            degradationTier = tier,
            detailLevel = detailLevel,
            primaryWeaponClass = if (primaryInconclusive) ForensicWeaponClass.UNKNOWN else rawPrimaryWeapon,
            primaryInconclusive = primaryInconclusive,
            primaryDegraded = primaryDegraded,
            killerDisplay = killerDisplay,
            embeddedArrowCount = embeddedArrows.size,
            timeline = resolvedTimeline,
            extraEvidence = extra,
            primaryCustomCauseId = if (primaryInconclusive) null else rawPrimaryCustomId,
            primaryCustomCauseLangKey = if (primaryInconclusive) null else rawPrimaryCustomKey,
            dogTagPreservedIdentity = hasDogTag
        )
    }

    private fun isCauseInconclusiveAtTier(
        weapon: ForensicWeaponClass,
        hasCustomCause: Boolean,
        tier: AutopsyDegradationTier,
        hasEmbeddedArrows: Boolean
    ): Boolean = when (tier) {
        AutopsyDegradationTier.INTACT -> weapon == ForensicWeaponClass.UNKNOWN && !hasCustomCause
        AutopsyDegradationTier.MODERATELY_DEGRADED -> {
            if (hasCustomCause && weapon == ForensicWeaponClass.UNKNOWN) false
            else weapon.degradedSoftTissueVague
        }
        AutopsyDegradationTier.SKELETAL_ONLY -> {
            if (weapon == ForensicWeaponClass.PIERCING_PROJECTILE && hasEmbeddedArrows) false
            else !weapon.leavesSkeletalEvidence
        }
    }

    private fun evaluateEventUnderDegradation(
        event: ForensicEventRecord,
        tier: AutopsyDegradationTier,
        detailLevel: ForensicDetailLevel,
        hasEmbeddedArrows: Boolean
    ): AutopsyTimelineEntry {
        // Non-combat markers (TIME_EXPIRED, GIVE_UP, QTE_FAILED) fade at skeletal stage
        if (event.specialMarker != null) {
            val inconclusive = tier == AutopsyDegradationTier.SKELETAL_ONLY
            return AutopsyTimelineEntry(
                stageKey = event.stageKey,
                weaponClass = ForensicWeaponClass.UNKNOWN,
                actorDisplay = null,
                bodyRegion = event.bodyRegion,
                specialMarker = if (inconclusive) null else event.specialMarker,
                degraded = tier == AutopsyDegradationTier.MODERATELY_DEGRADED,
                inconclusive = inconclusive
            )
        }

        val customId = event.customCauseId?.takeIf { it.isNotBlank() }
        val customKey = event.customCauseLangKey?.takeIf { it.isNotBlank() }
        val hasCustom = customId != null || customKey != null
        val inconclusive = isCauseInconclusiveAtTier(event.weaponClass, hasCustom, tier, hasEmbeddedArrows)
        val degraded = tier != AutopsyDegradationTier.INTACT && !inconclusive
        val actorDisplay = when {
            inconclusive || tier == AutopsyDegradationTier.SKELETAL_ONLY -> null
            tier == AutopsyDegradationTier.MODERATELY_DEGRADED && detailLevel == ForensicDetailLevel.FORENSIC_ANONYMOUS ->
                if (event.actorIsPlayer) ANONYMOUS_MASK else null
            else -> formatActorForDetailLevel(event.actorName, event.actorIsPlayer, detailLevel)
        }

        return AutopsyTimelineEntry(
            stageKey = event.stageKey,
            weaponClass = if (inconclusive) ForensicWeaponClass.UNKNOWN else event.weaponClass,
            actorDisplay = actorDisplay,
            bodyRegion = event.bodyRegion,
            specialMarker = null,
            degraded = degraded,
            inconclusive = inconclusive,
            customNotes = if (tier == AutopsyDegradationTier.SKELETAL_ONLY) emptyList() else event.customNotes,
            customCauseId = if (inconclusive) null else customId,
            customCauseLangKey = if (inconclusive) null else customKey
        )
    }

    private fun synthesizeEventsFromLegacyLog(
        log: DownedIncidentLog,
        primaryWeapon: ForensicWeaponClass
    ): List<ForensicEventRecord> {
        val out = mutableListOf<ForensicEventRecord>()
        fun addStep(stageKey: String, raw: String?) {
            if (raw.isNullOrBlank()) return
            val isMarker = raw == DownedIncidentLog.TIME_EXPIRED_MARKER ||
                raw == DownedIncidentLog.GIVE_UP_MARKER ||
                raw == DownedIncidentLog.QTE_FAILED_MARKER
            out += ForensicEventRecord(
                stageKey = stageKey,
                actorName = if (isMarker) null else raw,
                actorIsPlayer = !isMarker,
                weaponClass = if (isMarker) ForensicWeaponClass.UNKNOWN else primaryWeapon,
                specialMarker = if (isMarker) raw else null
            )
        }
        addStep("downed", log.downedBy)
        addStep("medium", log.worsenedToMediumBy)
        addStep("severe", log.worsenedToSevereBy)
        addStep("death", log.killedBy)
        return out
    }
}
