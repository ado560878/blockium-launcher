import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.commons.ClassRemapper
import org.objectweb.asm.commons.Remapper

buildscript {
    repositories {
        mavenCentral()
    }

    dependencies {
        classpath("org.ow2.asm:asm:9.8")
        classpath("org.ow2.asm:asm-tree:9.8")
        classpath("org.ow2.asm:asm-commons:9.8")
    }
}

plugins {
    id("java")
}

group = "com.blockium"
version = "1.0.0"

repositories {
    mavenCentral()
}

val asm = "9.8"

dependencies {
    implementation("org.ow2.asm:asm:$asm")
    implementation("org.ow2.asm:asm-tree:$asm")
    implementation("org.ow2.asm:asm-commons:$asm")
}

/**
 * The agent runs inside the JVM of the game it patches, so it has to load on the
 * oldest Java any supported Minecraft version uses. Java 8 is that floor: a
 * class file newer than the running JVM refuses to load, and the game would
 * start without cosmetics and without an error the player could act on.
 */
java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 8
    options.encoding = "UTF-8"
}

tasks.jar {
    archiveBaseName.set("blockium-agent")
    archiveVersion.set("")

    manifest {
        attributes(
            "Premain-Class" to "com.blockium.agent.Agent",
            "Agent-Class" to "com.blockium.agent.Agent",
            "Can-Retransform-Classes" to "true",
            "Can-Redefine-Classes" to "true",
            "Implementation-Title" to "Blockium cosmetics agent",
        )
    }

    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    from({
        configurations.runtimeClasspath.get().map { dependency ->
            if (dependency.isDirectory) dependency else zipTree(dependency)
        }
    }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
        exclude("module-info.class", "**/module-info.class")
    }
}

/**
 * Moves ASM into the agent's own package.
 *
 * The JVM appends the `-javaagent` jar to the system class path, and every
 * loader that ships its own ASM refuses to start when it finds a second copy of
 * `org.objectweb.asm.ClassReader`. Fabric does exactly that check at launch and
 * fails with "duplicate ASM classes found on classpath"; Forge and NeoForge
 * depend on their own ASM version for the same reason. Renaming the copy to
 * `com.blockium.agent.asm` keeps the agent self-contained without competing for
 * a package the game owns.
 */
val shadedPackage = "org/objectweb/asm"
val shadedTo = "com/blockium/agent/asm"

fun relocate(bytes: ByteArray): ByteArray {
    val remapper = object : Remapper() {
        override fun map(internalName: String): String =
            if (internalName.startsWith("$shadedPackage/")) {
                shadedTo + internalName.removePrefix(shadedPackage)
            } else {
                internalName
            }
    }

    val reader = ClassReader(bytes)
    val writer = ClassWriter(reader, 0)
    reader.accept(ClassRemapper(writer, remapper), 0)
    return writer.toByteArray()
}

val relocateAgent by tasks.registering {
    dependsOn(tasks.named("jar"))

    doLast {
        val jar = tasks.named<Jar>("jar").get().archiveFile.get().asFile
        val staged = File(jar.parentFile, jar.name + ".staged")

        ZipInputStream(jar.inputStream()).use { input ->
            ZipOutputStream(staged.outputStream()).use { output ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val name = entry.name
                    val bytes = input.readBytes()

                    val relocated = when {
                        name.startsWith("$shadedPackage/") && name.endsWith(".class") ->
                            Pair(shadedTo + name.removePrefix(shadedPackage), relocate(bytes))
                        // The directory entries of the old package would leave an empty
                        // `org/objectweb/asm` tree behind, which is noise in a jar that
                        // must not appear to contain ASM.
                        name.startsWith("org/") -> null
                        name.startsWith("com/blockium/agent/") && name.endsWith(".class") ->
                            Pair(name, relocate(bytes))
                        else -> Pair(name, bytes)
                    } ?: continue

                    output.putNextEntry(ZipEntry(relocated.first))
                    output.write(relocated.second)
                    output.closeEntry()
                }
            }
        }

        jar.delete()
        check(staged.renameTo(jar)) { "could not replace $jar with its relocated copy" }
    }
}

tasks.named("jar") {
    finalizedBy(relocateAgent)
}
