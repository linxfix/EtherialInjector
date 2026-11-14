dependencies { compileOnly(project(":module-api")) }
tasks.jar { manifest { attributes("Etherial-Module-API" to "1") } }
