# Текущая передача

**R006 — полная интеграция и документация релиза: `done` (2026-12-21).** Все этапы [PLAN.md](PLAN.md) выполнены. Подробности — в [CONTEXT.md](CONTEXT.md#r006--интеграция-и-релиз--завершён-2026-12-21).

Корень: `F:\Projects\Minecraft-Curse-Cycle`. Ветка: `main`, HEAD: `242b6abe`. Изменения R002–R006 и relay-документы остаются незакоммиченными.

## Итоговые проверки

Команды Gradle запускались с `GRADLE_USER_HOME=F:\System\Temp\opencode\gradle-home`.

| Команда | Результат |
| --- | --- |
| `runGametest --offline --no-daemon --max-workers=1 --rerun-tasks` | 370/370, без пропусков; `build/reports/gametest.xml` |
| `test compileGametestJava --offline --no-daemon --max-workers=1 --rerun-tasks` | 232/232 JUnit, без пропусков; GameTest скомпилированы |
| `build --offline --no-daemon --max-workers=1` | Сборка JAR версии 1.0.6 успешна |
| `git diff --check --ignore-space-at-eol` | Ошибок whitespace нет |

Устранены утечки embedded-игроков при завершении `ArmorDisabledGameTest` и при очистке после respawn в `ChallengeScenario`. Тесты Movement Memory используют поколение своего ID; Giant Player возрождается в подготовленной комнате. Проверки Classic сна, lifecycle и принятого урона проходят в полном наборе. Постоянные результаты записаны в [документации разработки](../development.md#интеграция-classic-и-overlay-2026-12-21).

## Границы проверки

- Синхронизация проверена двумя отдельными клиентскими JVM по loopback TCP: guest получил отказ без прав, operator сохранил Overlay и guest получил server broadcast.
- Полный live restart проверен: после остановки host JVM новый host загрузил тот же мир, а новый guest подтвердил настройки и active/history по TCP; host подтвердил сохранённую PersistentState generation и блок-маркер.
- Осталась только обычная граница этой автоматизации: проверка выполнена на локальных dev-клиентах и loopback, без внешней сети и ручного рендера GUI.

## Завершение эстафеты

Следующего этапа и открытых вопросов по R006 нет. Документы сохранены по режиму уборки из [FILES.md](FILES.md); закрыть эстафету можно явной командой `/relay-lifecycle Заверши эстафету в проекте F:\Projects\Minecraft-Curse-Cycle`.
