package org.ian.revivemod.common.damage

/**
 * Broad damage classifications used to determine the dominant cause of injury
 * for post-revive trauma recovery.
 */
enum class DamageCategory(val serializedName: String) {
    PHYSICAL("physical"),
    POISON("poison"),
    FIRE("fire"),
    FALL("fall"),
    EXPLOSION("explosion"),
    MAGIC("magic"),
    OTHER("other");

    companion object {
        fun fromName(name: String): DamageCategory? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}
