# Временные файлы эстафеты

Эстафета: полноценный режим наложения испытаний.
Корень проекта: `F:\Projects\Minecraft-Curse-Cycle`.
Режим уборки: по команде завершения.
Основание режима: режим по умолчанию skill; пользователь не просил автоматически удалять документы после завершения.

## Созданные временные файлы

Пути относительно корня проекта; до начала все отсутствовали.

| Путь | Назначение |
| --- | --- |
| `docs/relay/PLAN.md` | Этапы, согласованные требования и критерии готовности |
| `docs/relay/CONTEXT.md` | Решения пользователя, архитектурный контекст и открытые риски |
| `docs/relay/HANDOFF.md` | Текущая передача между этапами эстафеты |
| `docs/relay/FILES.md` | Учёт временных документов; удалить последним при закрытии |
| `F:\System\Temp\opencode\curse-cycle-test.log` | Диагностика Gradle test worker в R002 |
| `F:\System\Temp\opencode\gradle-home` | Junction к существующему Gradle cache для запуска Java с ASCII-путём; при уборке удалить только сам junction, не целевой каталог |
| `F:\System\Temp\opencode\isolate-failing-gametest.init.gradle` | Изолированный запуск Bitter Experience |
| `F:\System\Temp\opencode\isolate-damage-gametest.init.gradle` | Изолированный запуск сценариев урона |
| `F:\System\Temp\opencode\isolate-r006-cohort.init.gradle` | Изолированный запуск 106 сценариев R006 |
| `F:\System\Temp\opencode\r006-failures\failures.init.gradle` | Изолированный запуск шести классов для диагностики полного GameTest в R006 |
| `F:\System\Temp\opencode\r006-failures\resources\fabric.mod.json` | Тестовые entrypoints диагностики R006 |
| `F:\System\Temp\opencode\r006-live\init.gradle` | Временная Gradle-конфигурация для компиляции live client probe |
| `F:\System\Temp\opencode\r006-live\fabric.mod.json` | Metadata временного live client probe |
| `F:\System\Temp\opencode\r006-live\R006Probe.java` | Автоматизированная проверка двух TCP-клиентов, server settings broadcast и JVM restart |
| `F:\System\Temp\opencode\r006-live\run.py` | Запуск четырёх отдельных client JVM и сбор evidence live probe |
| `F:\System\Temp\opencode\r006-live\run-20261221-180822` | Evidence успешного live probe; сохранить до явного закрытия эстафеты |

## Используемые существующие файлы — сохранить

- `AGENTS.md`, исходники `src/`, тесты `src/test/` и `src/gametest/`, постоянная документация `docs/`.
- Архивы в `Промпты/`, в том числе `Промпты/relay-state.md`, `Промпты/relay-start.md`, `Промпты/review-plan.md`, `Промпты/review-results.md` и документы `Промпты/new-challenges/`. Они существовали до текущей эстафеты; изменение статуса прежнего ревью не делает их временными файлами этой очереди.
- Сохранить историю ревью и его открытые ручные/нагрузочные ограничения. Отмена integration не является доказательством успешной интеграции.

## Что сохранить перед уборкой

До удаления перенести в постоянную документацию готовый контракт режима, конфигурацию, правила совместимости, команды и результаты проверок. Актуализировать прежние ссылки, удалив обращения только к этим временным путям.
