# Текущая передача

Корень проекта: `F:\Projects\Minecraft-Curse-Cycle`.

Git: ветка `main`, HEAD `dec8c6b`. Рабочее дерево содержит незакоммиченные изменения из предыдущей задачи в `docs/configuration.md`, `src/main/java/com/cursecycle/client/gui/MainMenuScreen.java`, `src/main/java/com/cursecycle/state/CycleManager.java`, `src/main/resources/assets/cursecycle/lang/en_us.json`, `src/main/resources/assets/cursecycle/lang/ru_ru.json` и `src/test/java/com/cursecycle/state/CycleManagerTest.java`; они сохранены и не относятся к подготовке эстафеты.

План: [PLAN.md](PLAN.md). Контекст: [CONTEXT.md](CONTEXT.md).

Учёт временных файлов: [FILES.md](FILES.md).

## Текущий этап

ID: подготовка.

Статус: done.

Фактически сделано: созданы только документы эстафеты; продуктовый код и постоянная документация не менялись.

Существенные файлы: `docs/relay/PLAN.md`, `docs/relay/CONTEXT.md`, `docs/relay/FILES.md`, `docs/relay/HANDOFF.md`.

## Проверки

- При подготовке проверены ветка и состояние Git, существующие инструкции проекта и текущие реализации двух катаклизмов.
- `./gradlew test` и `./gradlew build` после создания документов не запускались: продуктовый код не изменялся.
- Не проверено: всё, что относится к новой сложности и Overlay.

## Незавершённое и вопросы пользователю

Модель вероятностей и значения по умолчанию согласованы: отдельный процент катаклизмов в Overlay; Classic `[3,2,1,0]`, `[2,3,2,1]`, `[1,2,3,3]` на порогах 1/20/50 дней; Overlay — 10%.

Первая волна ограничена двумя существующими испытаниями. Новые идеи катаклизмов можно добавить следующим этапом, но они не должны попасть в реализацию случайно.

## Следующая задача

R002 — добавить новую сложность и провести её через реестр и интерфейсы.

Прочитать: `PLAN.md`, `CONTEXT.md`, `AGENTS.md`, `docs/challenges.md`, `src/main/java/com/cursecycle/challenge/ChallengeDifficulty.java`.

Начать с: расширить enum сложности и проверить все switch/отображения, чтобы компиляция сразу подсветила непокрытые места.
