dependencies { api(project(":module-api")); api("org.ow2.asm:asm:9.7.1"); api("org.ow2.asm:asm-util:9.7.1"); testImplementation("org.junit.jupiter:junit-jupiter:5.11.4") }
tasks.test { useJUnitPlatform() }
