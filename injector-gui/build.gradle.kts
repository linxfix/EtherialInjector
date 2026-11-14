plugins { id("org.openjfx.javafxplugin"); application }
dependencies {
    implementation(project(":injector-bootstrap"))
    implementation(project(":injector-agent"))
    implementation(project(":module-api"))
}
javafx { version = "21.0.5"; modules("javafx.controls") }
application { mainClass.set("etherial.injector.gui.InjectorApplication") }

tasks.named<Sync>("installDist") { dependsOn(":injector-agent:jar") }
