dependencies { testImplementation(project(":injector-bootstrap")); testImplementation(project(":injector-agent")); testImplementation("org.junit.jupiter:junit-jupiter:5.11.4") }
tasks.test { useJUnitPlatform() }
