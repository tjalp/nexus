plugins {
    // Apply the shared build logic from a convention plugin.
    // The shared code is located in `buildSrc/src/main/kotlin/kotlin-jvm.gradle.kts`.
    id("buildsrc.convention.kotlin-jvm")
    id(libs.plugins.paperUserDevPlugin.get().pluginId)
    alias(libs.plugins.shadowPlugin)
    alias(libs.plugins.runPaperPlugin)
    alias(libs.plugins.kotlinPluginSerialization)
//    alias(libs.plugins.foojayResolverConventionPlugin)
}

version = "26.12.14"

repositories {
    mavenCentral()
    maven {
        name = "md-5"
        url = uri("https://repo.md-5.net/content/groups/public/")
    }
    maven {
        name = "papermc"
        url = uri("https://repo.papermc.io/repository/maven-public/")
    }
    maven {
        name = "libsdisguises-public"
        url = uri("https://mvn.lib.co.nz/public")
    }
}

dependencies {
    implementation(project(":common"))
    implementation(libs.configurateKotlinExtras)
    implementation(libs.commonsCollections)

    compileOnly(libs.icu4j) // downloaded in plugin loader
    compileOnly(libs.libsDisguises)

    paperweight.paperDevBundle(libs.versions.paperApi)
}

configurations.configureEach {
    resolutionStrategy.capabilitiesResolution.withCapability("org.spongepowered:configurate-core") {
        selectHighestVersion()
    }
}

tasks {
    val pluginVersion = version.toString()
    val icu4jVersion = libs.versions.icu4j.get()

    runServer {
        minecraftVersion("26.4")
        downloadPlugins {
//            github("libraryaddict", "LibsDisguises", "v26.9.26", "LibsDisguises-26.9.26-Github.jar")
//            hangar("ViaVersion", "5.9.1")
//            hangar("ViaBackwards", "5.9.1")
        }
    }

    shadowJar {
        archiveFileName.set("nexus-${version}.jar")

        manifest {
            attributes["paperweight-mappings-namespace"] = "mojang"
        }
    }

    processResources {
        filesMatching("paper-plugin.yml") {
            expand("version" to pluginVersion)
        }

        filesMatching("nexus-loader.properties") {
            expand("icu4jVersion" to icu4jVersion)
        }
    }
}

tasks.runServer {
    javaLauncher = javaToolchains.launcherFor {
        vendor = JvmVendorSpec.JETBRAINS
        languageVersion = JavaLanguageVersion.of(25)
    }
    jvmArgs("-XX:+AllowEnhancedClassRedefinition")
}

tasks.register<JavaExec>("generateMigrationScript") {
    group = "application"
    description = "Generate a migration script in the path plugin/src/main/resources/db/migration"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "net.tjalp.nexus.GenerateMigrationScriptKt"
}

tasks.register<Copy>("copyJarToDevPlugins") {
    group = "application"
    description = "Copy the built jar to the /dev/plugins/ directory for testing"

    // copy and rename file to "nexus.jar"
    dependsOn(tasks.shadowJar)
    from(tasks.shadowJar.get().archiveFile)
    rename { "nexus.jar" }
    into(file("../dev/plugins/"))
}

tasks.shadowJar {
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
//    exclude("META-INF/services/**")
    mergeServiceFiles {
        include("META-INF/services/**")
    }
}
