plugins {
    kotlin("jvm") version "2.0.0" apply false
    id("net.neoforged.moddev") version "2.0.151" apply false
}

val modGroupId = providers.gradleProperty("mod_group_id").get()
val modVersion = providers.gradleProperty("mod_version").get()

allprojects {
    group = modGroupId
    version = modVersion
}
