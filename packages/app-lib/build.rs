use std::ffi::OsString;
use std::path::PathBuf;
use std::process::{Command, exit};
use std::{env, fs};

fn main() {
    println!("cargo::rerun-if-changed=.env");
    println!("cargo::rerun-if-changed=java/gradle");
    println!("cargo::rerun-if-changed=java/src");
    println!("cargo::rerun-if-changed=java/build.gradle.kts");
    println!("cargo::rerun-if-changed=java/settings.gradle.kts");
    println!("cargo::rerun-if-changed=java/gradle.properties");
    println!("cargo::rerun-if-changed=java-agent/src");
    println!("cargo::rerun-if-changed=java-agent/build.gradle.kts");
    println!("cargo::rerun-if-changed=java-agent/settings.gradle.kts");
    println!("cargo::rerun-if-changed=java-agent/gradle/wrapper");

    set_env();
    build_java_jars();
    build_agent_jar();
}

fn set_env() {
    for (var_name, var_value) in
        dotenvy::dotenv_iter().into_iter().flatten().flatten()
    {
        if var_name == "DATABASE_URL" {
            // The sqlx database URL is a build-time detail that should not be exposed to the crate
            continue;
        }

        println!("cargo::rustc-env={var_name}={var_value}");
    }
}

fn build_java_jars() {
    let out_dir =
        dunce::canonicalize(PathBuf::from(env::var_os("OUT_DIR").unwrap()))
            .unwrap();

    println!(
        "cargo::rustc-env=JAVA_JARS_DIR={}",
        out_dir.join("java/libs").display()
    );

    let gradle_path = fs::canonicalize(
        #[cfg(target_os = "windows")]
        "java\\gradlew.bat",
        #[cfg(not(target_os = "windows"))]
        "java/gradlew",
    )
    .unwrap();

    let mut build_dir_str = OsString::from("-Dorg.gradle.project.buildDir=");
    build_dir_str.push(out_dir.join("java"));
    let exit_status = Command::new(gradle_path)
        .arg(build_dir_str)
        .arg("build")
        .arg("--no-daemon")
        .arg("--console=rich")
        .current_dir(dunce::canonicalize("java").unwrap())
        .status()
        .expect("Failed to wait on Gradle build");

    if !exit_status.success() {
        println!("cargo::error=Gradle build failed with {exit_status}");
        exit(exit_status.code().unwrap_or(1));
    }
}

/// Builds the cosmetics agent and places it where the crate embeds it.
///
/// The jar has to live at a fixed path inside the crate: it is included into the
/// executable with `include_bytes!`, which resolves at compile time. Copying the
/// Gradle output there keeps that path stable and keeps the shipped agent in step
/// with its sources, instead of embedding whatever was built last time.
fn build_agent_jar() {
    let gradle_path = fs::canonicalize(
        #[cfg(target_os = "windows")]
        "java-agent\\gradlew.bat",
        #[cfg(not(target_os = "windows"))]
        "java-agent/gradlew",
    )
    .unwrap();

    let exit_status = Command::new(gradle_path)
        .arg("build")
        .arg("--no-daemon")
        .arg("--console=rich")
        .current_dir(dunce::canonicalize("java-agent").unwrap())
        .status()
        .expect("Failed to wait on Gradle build");

    if !exit_status.success() {
        println!("cargo::error=Gradle build failed with {exit_status}");
        exit(exit_status.code().unwrap_or(1));
    }

    let built = PathBuf::from("java-agent/build/libs/blockium-agent.jar");
    let embedded = PathBuf::from("java-agent/blockium-agent.jar");

    if fs::copy(&built, &embedded).is_err() {
        println!(
            "cargo::error=Could not copy {} to {}",
            built.display(),
            embedded.display()
        );
        exit(1);
    }
}
