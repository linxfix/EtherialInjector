dependencies { api(project(":module-api")); api(project(":bytecode-engine")); implementation("com.fasterxml.jackson.core:jackson-databind:2.18.2"); implementation("org.slf4j:slf4j-api:2.0.16"); testImplementation("org.junit.jupiter:junit-jupiter:5.11.4") }
tasks.test { useJUnitPlatform() }
