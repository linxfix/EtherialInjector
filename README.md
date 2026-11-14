# ETHERIAL Runtime Injector

Runtime injector for Fabric Minecraft 1.21.11 on Java 21.

## Run

Start Fabric Minecraft, then run `ETHERIAL-AutoInject.bat`.

## Supported

- static `@Inject`
- `@At("HEAD")` and `@At("TAIL")`
- target arguments plus `CallbackInfo`
- already loaded target classes

Everything else is rejected. JVM retransformation cannot add fields, methods, interfaces, or change class hierarchy.

## Build

```powershell
gradle :injector-agent:jar :injector-bootstrap:jar
gradle -p etherial-live-mixin remapJar
```
