dependencies {
    api(project(":injector-core"))
    api("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    implementation("org.ow2.asm:asm:9.7.1")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.4")
}
tasks.test { useJUnitPlatform() }
