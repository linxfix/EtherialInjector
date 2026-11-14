# ETHERIAL Full Mixin Runtime — design

## Intent

Расширить ETHERIAL Runtime Injector от ограниченного ASM V11 до совместимого с Fabric/Mixin runtime, сохранив attach-сценарий и добавив раннюю фазу для изменений структуры классов.

## Goals

- Поддержать `@Redirect`, `@ModifyArg`, `@ModifyArgs`, `@ModifyVariable`, `@ModifyConstant`.
- Поддержать `@Accessor`, `@Invoker`, `@Shadow` и нестатические handlers.
- Поддержать cancellable callbacks и отмену метода.
- Поддержать `@At(INVOKE/FIELD/RETURN)` с ограничением `HEAD/TAIL`, а также `ordinal`, `slice`, `shift`, `locals`.
- Подключить Mixin plugins, refmap и MixinExtras.
- Добавить Fabric entrypoints, runtime-регистрацию блоков/предметов/сущностей и загрузку resource packs.
- Вести журнал применённых трансформаций и откатывать их, когда это поддерживает JVM.
- Сохранить понятные ошибки для функций, невозможных после загрузки класса.

## Non-goals and JVM limits

- Безопасное добавление полей/методов и изменение superclass/interfaces уже загруженного класса невозможно через стандартный JVM retransformation. Эти операции выполняются только ранним трансформером до определения класса.
- Для уже загруженных классов rollback структурных изменений не гарантируется; rollback ограничивается повторным восстановлением исходного байткода и доступными JVM redefine/retransform операциями.
- Нельзя обещать полную эквивалентность каждой версии Fabric/Minecraft без соответствующих mappings и зависимостей.

## Approaches

- Собственный ASM-движок: отвергнут — слишком много несовместимой семантики Mixin и MixinExtras.
- Только Sponge Mixin во время attach: недостаточно для ранних структурных изменений и lifecycle-регистраций.
- Гибридный runtime: выбран — Sponge Mixin отвечает за Mixin-семантику, ранний transformer за structural changes, отдельные runtime-сервисы за игровые registry/resource packs/rollback.

## Architecture

1. **Bootstrap phase** устанавливает Mixin service/transformer до загрузки целевых классов и обрабатывает plugins, refmap, MixinExtras и structural transformations.
2. **Attach phase** обнаруживает Fabric game loader, подключает mod JAR, регистрирует Mixin configs и запускает retransformation только для уже поддерживаемых классов.
3. **Runtime services** предоставляют entrypoint discovery, deferred registry registration и resource-pack provider lifecycle.
4. **Transformation journal** хранит target class, исходный/новый hash, список mixins и фазу применения; rollback проверяет, что класс не изменён внешним трансформером.
5. **Compatibility layer** сохраняет старые команды агента и переводит текущий V11 direct-ASM путь в fallback для минимальных конфигураций.

## Verification

- Unit tests для parsing configs, refmap, plugins, callback cancellation, locals/ordinal/slice и journal.
- Integration tests на тестовом Fabric-модуле с каждым типом injection.
- Smoke test attach к клиенту: entrypoints, registry objects, resource pack, rollback.
- Отдельные тесты подтверждают отказ с объяснением для structural changes после загрузки класса.
