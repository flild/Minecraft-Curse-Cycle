# Текущая передача

Корень проекта: `F:\Projects\Minecraft-Curse-Cycle`.

Git: ветка `main`; рабочее дерево содержит незакоммиченные изменения предыдущей эстафеты R002–R006. Новая реализация не начата. Не выполнять reset, commit или push без отдельного запроса пользователя и не переписывать существующие изменения вслепую.

План: [PLAN.md](PLAN.md). Контекст: [CONTEXT.md](CONTEXT.md). Учёт временных файлов: [FILES.md](FILES.md).

## Текущий этап

ID: R001 — общий контракт десяти новых катаклизмов и runtime-контур.

Статус: done.

Созданы только документы эстафеты для десяти новых катаклизмов. В продуктовый код, постоянную документацию, ассеты и тесты в рамках этой подготовки изменений не вносилось.

## Согласованный объём

В эстафету входят:

- `earthquake` — «Земля ходит ходуном»;
- `volcanic_eruption` — «Вулкан проснулся»;
- `supercell_storm` — «Последний прогноз погоды»;
- `lightning_storm` — «Гнев небес»;
- `spatial_rift` — «Разрыв пространства»;
- `tornado` — «Ураган»;
- `gravity_storm` — «Гравитационная буря»;
- `tsunami` — «Волна идёт»;
- `blizzard` — «Белая мгла»;
- `blood_moon` — «Красная луна».

Все они должны быть длительными глобальными испытаниями, активными до следующей смены. Их фактическое воздействие локально относительно игроков, а угроза следует за игроком или телепортируется к проверенной области вокруг него. У каждого катаклизма должны быть спокойные окна примерно 20–30 секунд, работа в Overworld/Nether/End, безопасный урон, понятное предупреждение, корректный HUD и очистка при завершении.

## Проверки

- Для новой реализации не запускались: код R001 ещё не изменён.
- Унаследованные проверки предыдущей эстафеты не считаются проверками новых катаклизмов. Их результаты и ограничения сохранены в постоянных документах проекта.
- После реализации потребуются JUnit, адресные GameTest для каждого профиля, проверки трёх измерений/границы/незагруженных чанков/очистки, клиентские пробы HUD и визуальных эффектов, `processGametestResources` при использовании init-профилей и `git diff --check`.

## Состояние R001

Изучены `CycleManager`, `CurseCycleState`, `RouletteSelector`, `Challenge`, `ChallengeRegistry`, `ChallengeUtils`, регистрация lifecycle в `CurseCycleMod`, а также `BlackHoleChallenge` и `MeteorShowerChallenge`. Подтверждено:

- глобальные испытания получают `onTick` для каждого онлайн игрока;
- замена испытания, смена режима и отключение ID вызывают `onStopWorld`;
- Overlay уже использует общий `RouletteSelector.isEligibleOverlayCandidate`, а правила пар находятся в селекторе;
- `double_challenge` разворачивается через `ChallengeUtils.resolveToActiveIds`, поэтому его совместимость нужно проверять до активации пары;
- существующие катаклизмы используют отдельные bounded runtime, владельцев сессий и очистку, что подходит как образец для общего контроллера;
- новый `CatastrophePhaseRuntime` пока предоставляет lifecycle API и не подключён к конкретному катаклизму, поскольку реализация профилей начинается с R002.

Матрица фаз, воздействия, владельцев и очистки утверждена пользователем и записана в [CONTEXT.md](CONTEXT.md), раздел «R001 — рекомендуемый контракт на согласование». Утверждены capability-based совместимость и визуальная/сущностная модель `tsunami` без временных водяных блоков.

Добавлены:

- `src/main/java/com/cursecycle/challenge/CatastrophePhaseRuntime.java` — общий контроллер фаз `CALM/WARNING/ACTIVE`, сессий игроков, владельцев ресурсов, проверки загруженной области и очистки;
- `src/main/java/com/cursecycle/challenge/ChallengeCapability.java` — capability-профили механик;
- `src/main/java/com/cursecycle/challenge/ChallengeCompatibility.java` — единый предикат совместимости;
- обновлены `ChallengeUtils`, `RouletteSelector` и `CycleManager`, чтобы автоматический/ручной `double_challenge` и Overlay применяли общий предикат.

## Незавершённое и вопросы пользователю

- Решить, нужны ли внешние ассеты для отдельных катаклизмов после первой визуальной пробы. Если нужны, записать источник и свободную лицензию.

## Следующая задача

R001 — общий контракт десяти катаклизмов и runtime-контур.

Прочитать: `PLAN.md`, `CONTEXT.md`, `src/main/java/com/cursecycle/state/CycleManager.java`, `src/main/java/com/cursecycle/roulette/RouletteSelector.java`, `src/main/java/com/cursecycle/challenge/impl/BlackHoleChallenge.java`, `src/main/java/com/cursecycle/challenge/impl/MeteorShowerChallenge.java`, `docs/challenges.md` и `docs/configuration.md`.

Следующий этап: R002 — `earthquake`. Прочитать `docs/relay/CONTEXT.md`, `src/main/java/com/cursecycle/challenge/CatastrophePhaseRuntime.java`, `BlackHoleChallenge.java`, `MeteorShowerChallenge.java` и начать реализацию конкретного профиля и механики.
