# Справочник операций EDT Dark Factory

**Версия 1.4.0.20261216-update01** · [Выбор интерфейса](#access) · [Пример вызова](#compact) · [Исполнитель](#worker) · [Меню EDT](#menus) · [Что проверено](#limits)

Чтобы найти команду по имени, используйте поиск браузера. Чтобы начать с задачи, выберите раздел. Для запроса к хосту нужны имя группы из столбца MCP и точное имя операции из первого столбца.

| Разработка | Проверка и работа с агентом |
| --- | --- |
| [Проекты, рабочая область и базы](#workspace) | [Диагностика, проверки и справка](#diagnostics) |
| [Поиск по коду и метаданным](#search) | [Сборка, загрузка и запуск 1С](#delivery) |
| [Чтение и правка BSL](#bsl) | [Тестовый клиент, печать, YAxUnit и Vanessa](#tests) |
| [Объекты конфигурации и расширения](#metadata) | [Отладка, замеры и журналы](#debug) |
| [Формы, команды и обработчики](#forms) | [Поручения, фоновые задания и результаты](#tasks) |
| [Запросы, СКД и табличные макеты](#reports) | [Что доступно исполнителю](#worker) |
| [Регистры и проверка данных](#registers) | [Чат EDT и инструменты агента](#chat) |
| [Сравнение, объединение и Git](#merge) | [Команды, меню и окна EDT](#menus) |

<a id="access"></a>

## Как выбрать интерфейс и проверить доступ

| Где работаете | Как проверить доступ |
| --- | --- |
| Внешний агент через MCP | После инициализации вызовите `tools/list`, затем `edt.help`. В таблицах показан состав плагина при локальном хосте с политикой `ALLOW` и фильтром `*`. Настройки экземпляра могут сузить список. |
| Чат в EDT | Выберите проект и модель. Чат использует имена из первого столбца напрямую. Перед выполнением действуют правила доступа и подтверждения. Для кнопок редактора смотрите [меню EDT](#menus). |
| Агент, которому поручили подзадачу | Дополнительно действуют список разрешённых инструментов выбранного профиля, ограничения родительского агента и настройки запуска. |
| Исполнитель `agent_worker` | Пометка **Исполнитель** в последнем столбце означает, что инструмент можно назначить. Для запуска нужны отдельный хост и явное поручение. См. [ограничения исполнителя](#worker). |

**Обозначения в таблицах.** Обычная строка относится к MCP и чату при доступности соответствующего модуля. **Фильтр** означает метку `sensitive` или `local-exec`. При привязке за пределами loopback фильтр `*` такие имена не открывает. **Токен** означает требование `validation_token` для изменения. **Окно** отмечает связь с модулем интерфейса или редактором. Для GSD есть отдельное условие. Прочерк означает отсутствие этих пометок. Наличие команды в списке само по себе не даёт прав на базу, запись или запуск.

Хост сначала учитывает запрет `-имя`, затем явно включённые имена и только потом `*`. Для полного действия `*` нужны локальный адрес loopback и `ALLOW`. Политики `ASK` и `DENY` блокируют вызовы инструментов по MCP, в том числе чтение. В MCP нет интерактивного подтверждения через чат. Исключение целой группы скрывает её из компактной выдачи. Индивидуальный запрет задают по точному имени операции.


<a id="compact"></a>

## Вызовы через компактный MCP

Например, нужно узнать, какие документы меняют остатки. Вызовите **`edt.help`** и передайте следующие аргументы.

```json
{"args":{"op":"edt_find_references"}}
```

Ответ содержит `entry` и `contract.inputSchema`. Для этого примера `entry` равен **`edt.search`**. Передайте ему имя операции и параметры, подставив свои проект и регистр.

```json
{"op":"edt_find_references","args":{"projectName":"УчебнаяКонфигурация","objectFqn":"AccumulationRegister.КартаЗапасов","mode":"register_map"}}
```

| Что нужно | Что передать |
| --- | --- |
| Проверить подключение | Вызвать `edt.status` с `{}`. Выполняется `edt_bridge_status` |
| Узнать группы | В `edt.help` передать `{"args":{"action":"catalog"}}` |
| Найти операции | `{"args":{"action":"operations","group":"edt.diff","filter":"merge","offset":0,"limit":20}}`. Допустим синоним `list`. По умолчанию выдаются 20 строк, максимум 50 на страницу |
| Прочитать одну или несколько схем | Внутри `args` задать `action=contract` и `op` либо `action=contracts` и `ops` с 1–8 разными именами. При наличии `op` или `ops` действие определяется автоматически |
| Получить развёрнутый список | У метода MCP `tools/list` указать `params.profile=legacy`. В этом режиме `tools/call` получает имя операции и её аргументы напрямую |
| Выбрать способ работы с 1С | У `edt.run` указать `op=route`, внутри `args` передать `project` и `intent` из `code`, `query`, `data`, `ui`, `scenario`. Результат — план без запуска. Есть сокращения `op=prepare` для `edt_runtime_prepare` и `op=ui` для `edt_ui_run` |

Доступные группы — `edt.status`, `edt.search`, `edt.inspect`, `edt.edit`, `edt.diff`, `edt.check`, `edt.run`, `edt.debug`, `edt.task`, `edt.help`. Группа определяется маршрутизатором. Например, `run_yaxunit_tests` и `step` вызываются через `edt.edit`. У `edt.help` поле `op` находится **внутри** `args`. У остальных групп оно снаружи. Значения `action`, `command`, `operation` и `mode` в таблицах принадлежат параметрам конкретного инструмента. Они не добавляют новых команд MCP.

Через `resources/list` и `resources/read` доступны дерево рабочей области `codepilot://workspace/tree`, файл `codepilot://workspace/file?path=…`, диагностика `codepilot://state/diagnostics` и сеанс `codepilot://state/session`. Список шаблонов системных инструкций запрашивают через `prompts/list`, текст через `prompts/get`. Имена — `build`, `plan`, `explore`, `subagent`.


<a id="workspace"></a>

## Проекты, рабочая область и базы

Начните с `edt_ready` и `edt_infobase_state`. Обновление списка регистраций в `edt_infobase_bind` и сравнение содержимого в `edt_infobase_refresh` решают разные задачи.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `edt_bridge_status` | `edt.status` | Узнать версию, состояние моста и доступные части интерфейса EDT. | — |
| `edt_ready` | `edt.status` | Проверить модель проекта и её зависимости. `database=bound` проверяет привязку по UUID, `database=equal` — синхронизацию. При `database=connected` SDK сообщает только о наличии контейнера синхронизации. В этой версии `connected_verified=false`, поэтому проверка подключения остаётся заблокированной (`database_connected_not_verified`). | — |
| `edt_session_summary` | `edt.status` | Сводка по проекту, синхронизации, отладке и выбранному запуску. | — |
| `edt_project_create` | `edt.edit` | Создать самостоятельный проект конфигурации в свободном каталоге. Вернётся номер задания. | — |
| `workspace_import_project` | `edt.edit` | Зарегистрировать существующий проект из каталога в рабочей области. | — |
| `import_project_from_infobase` | `edt.edit` | Создать проект из доступной информационной базы. | — |
| `edt_project_from_application` <br>`mode` → `create`, `compare`<br>`action` → `run`, `cleanup` | `edt.edit` | Создать или сравнить проект по приложению EDT, убрать созданные служебные ресурсы. | — |
| `workspace_remove_project` | `edt.edit` | Снять проект с регистрации, сохранив исходники. Сначала проверить план через dry_run. | — |
| `workspace_close_project` | `edt.edit` | Закрыть проект без удаления из рабочей области. По умолчанию показывается план. | — |
| `workspace_switch_project_family` | `edt.edit` | Переключить набор открытых проектов с учётом зависимостей. Сверить план закрытия. | — |
| `workspace_project_references` <br>`action` → `inspect`, `add` | `edt.edit` | Проверить ссылки Eclipse между проектами или добавить статическую ссылку. | — |
| `edt_project_context` <br>`action` → `inspect`, `set` | `edt.edit` | Прочитать или задать контекст проекта. Для управления связями расширений нужна поддержка соответствующего адаптера. | — |
| `edt_clean_project` | `edt.edit` | Запросить пересборку проекта. Готовность модели проверить отдельно. | — |
| `connect_infobase` <br>`kind` → `file`, `standalone` | `edt.edit` | Подключить файловую базу или автономный сервер к проекту. | — |
| `edt_infobase_bind` <br>`action` → `list`, `refresh`, `preview`, `apply` | `edt.edit` | Перечитать список зарегистрированных баз и привязать проект к точному UUID после предпросмотра. | Фильтр |
| `edt_infobase_state` | `edt.edit` | Проверить синхронизацию проекта и базы. Для идентификации поставки запросить delivery_identity. | — |
| `edt_infobase_refresh` | `edt.edit` | Получить изменения из привязанной базы для сравнения. Обнаруженные конфликты требуют отдельного решения. | — |
| `edt_infobase_provision` <br>`kind` → `file`, `server`<br>`server_operation` → `create`, `restore`, `bind` | `edt.edit` | Подготовить файловую или серверную базу, включая восстановление DT. Нужны разрешённый каталог или параметры сервера. | — |
| `edt_infobase_cleanup` <br>`action` → `preview`, `apply` | `edt.edit` | Убрать новую файловую базу, созданную с disposable_test_base=true. Нужны owned_base_id, base_uuid и хеш плана. | — |
| `get_infobase_credentials` | `edt.inspect` | Узнать имя пользователя и наличие настроенной аутентификации для базы. Пароль не возвращается. | Фильтр |
| `edt_standalone_server` <br>`action` → `start`, `stop`, `restart` | `edt.edit` | Управлять автономным сервером проекта. | — |
| `get_standalone_server_status` | `edt.status` | Проверить состояние автономного сервера. | — |
| `resolve_web_client_url` | `edt.inspect` | Определить адрес веб-клиента по настройкам приложения. | — |
| `edt_creation_audit_cleanup` | `edt.edit` | Проверить и убрать только специально помеченный проект проверки создания BridgeCreation. | — |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="search"></a>

## Поиск по коду и метаданным

Для точного поиска владельца реквизита сверьте полный путь объекта, табличной части и колонки. Поиск по строке даёт только кандидатов.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `list_files` | `edt.inspect` | Посмотреть содержимое каталога в разрешённой рабочей области. | — |
| `glob` | `edt.search` | Найти файлы по шаблону пути. | — |
| `grep` | `edt.search` | Найти строки по текстовому шаблону с ограничениями области поиска. | — |
| `edt_search_in_code` <br>`searchType` → `text`, `regex`<br>`scope` → `all`, `modules`, `queries`, `dcs`<br>`source` → `saved`, `current` | `edt.search` | Искать в модулях, запросах и СКД средствами EDT. Можно выбрать текущий или сохранённый текст. | Исполнитель |
| `edt_find_references` <br>`mode` → `references`, `dependencies`, `register_map`<br>`direction` → `in`, `out`, `both` | `edt.search` | Найти ссылки на объект, проследить зависимости или построить карту движений регистра. | Исполнитель |
| `scan_metadata_index` | `edt.inspect` | Отобрать объекты из индекса метаданных выбранного проекта. | Исполнитель |
| `edt_metadata_details` | `edt.inspect` | Уточнить свойства, типы и состав объекта по полному имени метаданных. | Исполнитель |
| `edt_get_configuration_properties` | `edt.inspect` | Прочитать свойства конфигурации проекта. | — |
| `edt_get_tags` | `edt.inspect` | Перечислить теги проекта. | — |
| `edt_get_objects_by_tags` | `edt.inspect` | Найти объекты проекта по тегам. | — |
| `edt_list_modules` | `edt.inspect` | Найти модули в проекте. | — |
| `edt_get_module_structure` | `edt.inspect` | Посмотреть структуру модуля без чтения всего текста. | — |
| `edt_get_method_call_hierarchy` <br>`direction` → `callers`, `callees`, `both` | `edt.inspect` | Найти вызывающие и вызываемые методы по модели EDT. | — |
| `edt_get_project_call_graph` | `edt.inspect` | Построить граф вызовов для проекта. | — |
| `edt_go_to_definition` | `edt.inspect` | Получить адрес определения символа из позиции в коде. | — |
| `edt_get_symbol_info` | `edt.inspect` | Уточнить сведения о символе в коде. | — |
| `get_bookmarks` | `edt.inspect` | Посмотреть закладки рабочей области. | — |
| `get_tasks` | `edt.inspect` | Найти маркеры задач рабочей области. | — |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="bsl"></a>

## Чтение и правка BSL

Перед записью прочитайте нужную редакцию. После записи сверьте сохранённый текст и диагностику той же версии. После отката проверяйте отклонённый текст отдельно.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `read_file` <br>`source` → `saved`, `current` | `edt.inspect` | Прочитать сохранённый файл или текущую редакцию в доступном редакторе. | Исполнитель |
| `bsl_list_methods` | `edt.inspect` | Перечислить процедуры и функции модуля. | — |
| `bsl_get_method_body` | `edt.inspect` | Прочитать тело конкретной процедуры или функции. | Исполнитель |
| `bsl_analyze_method` | `edt.inspect` | Разобрать структуру и обращения внутри выбранного метода. | — |
| `bsl_symbol_at_position` | `edt.inspect` | Определить символ на указанной строке и позиции. | — |
| `bsl_type_at_position` | `edt.inspect` | Узнать вычисленный тип выражения в этой позиции. | — |
| `bsl_scope_members` | `edt.inspect` | Перечислить доступные в точке кода имена с учётом контекста. | — |
| `bsl_module_context` | `edt.inspect` | Определить контекст исполнения модуля. | — |
| `bsl_module_exports` | `edt.inspect` | Посмотреть экспортный интерфейс модуля. | Исполнитель |
| `edt_content_assist` | `edt.inspect` | Запросить варианты автодополнения в позиции редактора. | — |
| `edit_file` | `edt.edit` | Заменить точный фрагмент разрешённого файла. Проверить редакцию и диагностику после сохранения. | Исполнитель |
| `write_file` | `edt.edit` | Записать файл целиком. Для перезаписи нужен явный overwrite. | Исполнитель |
| `edt_change_set` <br>`action` → `begin`, `status`, `write_text`, `write_bsl_checked`, `rollback` | `edt.edit` | Зафиксировать исходное состояние файлов, проверить запись BSL и при необходимости откатить собственные изменения. | — |
| `workspace_copy_transform` | `edt.edit` | Скопировать текстовый файл с заменами и предварительной проверкой. | — |
| `workspace_copy_transform_batch` | `edt.edit` | Выполнить набор копирований с общими заменами. Сначала проверить dry_run. | — |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="metadata"></a>

## Объекты конфигурации и расширения

Для операции с токеном сначала передайте `edt_validate_request` поля `project`, `operation` и `payload`. При изменении состава запроса получите новый токен. У `dcs_manage`, `extension_manage` и `external_manage` в `payload` нужен точный `command` изменения. Чтение через эти команды не требует токена.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `edt_validate_request` | `edt.check` | Проверить параметры будущего изменения и получить одноразовый validation_token на тот же проект и данные. | Исполнитель |
| `edt_creation_defaults` | `edt.inspect` | Сверить стандартные значения при создании объекта и фактические свойства в модели. | — |
| `create_metadata` | `edt.edit` | Создать объект выбранного вида. Допустимые виды указаны в поле kind контракта. | Исполнитель<br>Токен |
| `add_metadata_child` | `edt.edit` | Добавить дочерний объект, например реквизит, табличную часть, команду или макет. Указать точного владельца. | Исполнитель<br>Токен |
| `update_metadata` <br>`changes.children_ops[].op` → `rename`, `delete`, `set` | `edt.edit` | Изменить свойства через set и unset. В changes.children_ops доступны rename, delete и set для существующих элементов. | Исполнитель<br>Токен |
| `ensure_module_artifact` | `edt.edit` | Создать отсутствующий модуль поддерживаемого объекта. | Исполнитель<br>Токен |
| `edt_field_type_candidates` | `edt.inspect` | Подобрать допустимые типы поля в контексте модели. | — |
| `edt_rename_metadata` | `edt.edit` | Просмотреть переименование со ссылками. Для применения нужен свежий expected_preview_sha256. | — |
| `edt_delete_preview` | `edt.inspect` | Показать затрагиваемые объекты, входящие ссылки и запреты перед удалением. | — |
| `delete_metadata` | `edt.edit` | Удалить объект по проверенному запросу. Предпросмотр сам по себе права на удаление не даёт. | Токен |
| `edt_predefined` <br>`action` → `read`, `create`, `update`, `delete` | `edt.edit` | Прочитать и изменить предопределённые данные объекта. | — |
| `inspect_role_rights` | `edt.inspect` | Прочитать права роли, ограничения доступа и редакцию. | — |
| `mutate_role_rights` <br>`operations[].op` → `set_right`, `set_config_right`, `set_flags`, `clear_object`, `replace_rls`, `clear_rls` | `edt.edit` | Изменить права и RLS по операциям с проверкой ожидаемой редакции роли. | Токен |
| `extension_manage` <br>`command` → `list_projects`, `list_objects`, `create`, `adopt`, `set_state` | `edt.edit` | Найти расширения и их объекты. Создать расширение, заимствовать объект или настроить состояние свойства. | Исполнитель<br>Токен |
| `migrate_to_extension_native` <br>`mode` → `dry_run`, `apply` | `edt.edit` | Перенести поддерживаемое изменение в расширение штатными средствами EDT. Сначала проверить план. | — |
| `edt_extension_smoke` | `edt.edit` | Проверить на тестовом проекте базовый сценарий для расширения. | — |
| `external_manage` <br>`command` → `list_projects`, `list_objects`, `details`, `create_report`, `create_processing` | `edt.edit` | Найти проекты внешних объектов, прочитать сведения, создать внешнюю обработку или отчёт с родительским проектом. | Токен |
| `edt_external_smoke` | `edt.edit` | Проверить базовый сценарий внешнего объекта в выделенном проекте. | — |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="forms"></a>

## Формы, команды и обработчики

Дерево формы в модели EDT и фактическая форма после открытия в 1С могут отличаться. Для проверки динамически созданных элементов перейдите к [тестовому клиенту](#tests).

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `create_form` | `edt.edit` | Создать форму для заданного владельца и назначения. | Исполнитель<br>Токен |
| `copy_managed_form` <br>`action` → `preview`, `apply` | `edt.edit` | Перенести управляемую форму с модулем и привязками. Проверить недостающие реквизиты до применения. | — |
| `apply_form_recipe` <br>`attributes[].action` → `create`, `update`, `upsert`, `remove`, `add`, `new`, `set`, `patch`, `modify`, `ensure`, `apply`, `merge`, `delete`, `drop`<br>`mode` → `upsert`, `create`, `update` | `edt.edit` | Создать или обновить форму, её реквизиты и расположение элементов по описанию. | Токен |
| `inspect_form_layout` | `edt.inspect` | Прочитать дерево формы, свойства, привязки и условное оформление. Для одного свойства есть property_query. | Исполнитель |
| `mutate_form_model` <br>`operations[].op` → `set_form_props`, `add_group`, `add_field`, `add_table`, `add_command`, `set_command`, `add_button`, `set_item`, `remove_item`, `move_item`, `add_event_handler`, `set_event_handler`, `remove_event_handler`, `add_handler`, `set_handler` | `edt.edit` | Менять элементы, команды и обработчики управляемой формы. Реквизиты формы подготовить отдельно. | Исполнитель<br>Токен |
| `edt_ordinary_form` <br>`action` → `inspect`, `replace_module_text`, `set_title`, `prepare_draft`, `inspect_draft`, `apply_draft`, `discard_draft`<br>`draft_action` → `replace_module_text`, `set_title` | `edt.edit` | Читать Form.oform, менять текст модуля и локализованный заголовок, проверять и применять черновик. Для заголовков поддержаны версии структуры 25–27. | — |
| `inspect_command_interface` <br>`operations[].op` → `prune_orphans`, `delete`, `set_visibility`, `set_role_visibility`, `place_commands`, `order_commands` | `edt.inspect` | Прочитать командный интерфейс и просмотреть результат предполагаемых операций. | — |
| `mutate_command_interface` <br>`operations[].op` → `prune_orphans`, `delete`, `set_visibility`, `set_role_visibility`, `place_commands`, `order_commands` | `edt.edit` | Изменить состав, порядок и видимость команд по проверенному preview_sha256. | Токен |
| `edt_editor_form_preview` <br>`mode` → `list`, `select` | `edt.edit` | Выбрать страницу или элемент открытой формы и получить предпросмотр в EDT. | Окно |
| `edt_editor_gallery` | `edt.edit` | Снять серию изображений страниц управляемой формы в редакторе EDT. | Окно |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="reports"></a>

## Запросы, СКД и табличные макеты

Для изменения двух ячеек в одном макете сначала прочитайте исходные значения, передайте обе правки в одном `patch` и проверьте предпросмотр. После применения сверьте `export.state`. Если экспорт ещё идёт или завершился ошибкой, проверьте `export.nextAction` перед повторной записью.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `validate_query` | `edt.check` | Проверить запрос по модели и метаданным проекта. Исполнение в базе проверяется отдельно. | Исполнитель |
| `dcs_manage` <br>`command` → `get_summary`, `list_nodes`, `create_schema`, `upsert_dataset`, `upsert_param`, `upsert_field`, `list_border_appearance`, `upsert_border_appearance` | `edt.edit` | Читать узлы и структуру СКД, создавать схему, настраивать наборы, параметры, вычисляемые поля и оформление границ. | Исполнитель<br>Токен |
| `inspect_template` | `edt.inspect` | Прочитать ячейки, параметры и именованные области макета. | — |
| `render_template` | `edt.edit` | Оформить секции табличного макета по описанию. | Токен |
| `edt_spreadsheet` | `edt.edit` | Читать ячейки и области с нумерацией от единицы. В patch доступны cells, merges, areas, columnWidths, rowHeights. Для записи нужны apply=true и хеш предпросмотра. | Исполнитель |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="registers"></a>

## Регистры и проверка данных

**От регистра к документу.** [Поиск ссылок](#search) в режиме `register_map` показывает регистраторов, обращения и участки исходного кода. Факт движения подтверждается в разрешённой базе. Связать произвольную строку отчёта с движениями автоматически эта команда не обещает.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `edt_test_data` <br>`action` → `begin`, `register`, `list`, `preview_cleanup`, `close`, `create`, `create_status`, `cleanup`, `cleanup_status`, `create_set`, `set_status`, `advance_set`, `preview_set_cleanup`, `cleanup_set`, `pause_set`, `resume_set` | `edt.run` | Вести журнал и именованные наборы тестовых данных. Учитывать связи, созданные записи и план очистки. | Фильтр |
| `edt_data_assert` <br>`action` → `start`, `status`<br>`checks[].kind` → `scalar_equals`, `row_count_equals` | `edt.run` | Проверить значение или число строк запроса на уже запущенном собственном хосте Native API в текущей базе. | Фильтр |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="merge"></a>

## Сравнение, объединение и Git

**Последовательность для BSL и MXLX.** Запустите `edt_compare`, дождитесь результата и прочитайте дерево. Новое сравнение начинается без выбранных изменений. Основной проект MAIN слева, источник OTHER справа. Задайте правило для узла, проверьте результат и сохраните его в плане. Вызов `edt_merge_apply` меняет MAIN по хешу актуального плана. После применения перечитайте объект и проверьте соседние данные. Сохранение в редакторе макета не заменяет применение плана.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `edt_compare` <br>`action` → `start`, `sessions`, `status`, `tree`, `details`, `removal_impact`, `close`, `open_ui`, `handoff`, `spreadsheet_git_diff` | `edt.diff` | Открыть сравнение проектов, посмотреть дерево и последствия удаления, передать результат в интерфейс EDT. | — |
| `edt_merge_plan` <br>`rule` → `keep_main`, `take_other`, `prefer_main`, `prefer_other` | `edt.diff` | Прочитать план объединения или задать правило для узла. Основной проект находится слева. | — |
| `edt_merge_result` <br>`action` → `read`, `write`, `patch`, `open_ui`, `close_ui`, `patch_cells`, `semantic_diff`, `auto_merge`, `resolve_conflicts`, `reveal_difference`, `set_highlighting`, `ui_state`, `save_ui`, `reset_result`, `merge_mode`<br>`mode` → `MAIN`, `OTHER`, `PRIORITY_MAIN`, `PRIORITY_OTHER` | `edt.diff` | Править результат BSL или макета, открывать редактор, разрешать конфликты и сохранять результат в плане. | — |
| `edt_merge_checkpoint` <br>`action` → `save`, `read`, `restore` | `edt.diff` | Сохранить промежуточный результат или восстановить его в совместимом сравнении. | — |
| `edt_merge_apply` | `edt.diff` | Применить план в основном проекте по свежему expected_plan_sha256. Проверить состояние после завершения. | — |
| `git_inspect` <br>`operation` → `status`, `branch_list`, `remote_list`, `log`, `diff_summary`, `line_history`, `review_since_acceptance` | `edt.inspect` | Проверить ветки, историю, разницу и происхождение строки. Для перехода к задаче нужны данные поставки и совпадающая редакция. | — |
| `git_mutate` <br>`operation` → `init`, `create`, `create_repo`, `clone`, `remote_add`, `remote_set_url`, `fetch`, `pull`, `push`, `checkout`, `create_branch`, `add`, `commit` | `edt.edit` | Управлять локальным репозиторием, ветками, коммитами и обменом с сервером. Для удалённых действий нужны доступ и отдельное разрешение. | — |
| `git_clone_and_import_project` | `edt.edit` | Клонировать репозиторий и импортировать проект в рабочую область. | — |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="diagnostics"></a>

## Диагностика, проверки и справка

Проверки EDT и BSL Language Server дают отдельные результаты. Для проверки сохранённой редакции через BSL LS нужны совместимый коннектор и включённый `codepilot.bsl.taskValidation`. Успех записи BSL сам по себе не подтверждает работоспособность в 1С.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `get_diagnostics` <br>`scope` → `project`, `file`, `module`, `active_editor`, `all`<br>`format` → `detailed`, `summary` | `edt.check` | Получить замечания для файла, проекта или редактора. Для сводки выбрать format=summary. Инструмент добавляет модуль интерфейса. | Исполнитель<br>Окно |
| `edt_get_problem_summary` | `edt.inspect` | Сгруппировать проблемы модели проекта EDT. | — |
| `edt_check` <br>`action` → `start`, `status`, `cancel`, `baseline`, `changes`, `details`, `receipt`, `validate_file`<br>`section` → `files`, `diagnostics`, `diagnostics_added`, `diagnostics_removed` | `edt.check` | Снять исходные замечания и сравнить изменения, проверить файл или запустить проверки. Для запуска с обновлением нужна разрешённая база. | — |
| `edt_diagnostics` <br>`command` → `metadata_smoke`, `trace_export`, `analyze_error`, `update_infobase`, `launch_app` | `edt.check` | Запустить проверку метаданных, экспорт трассы, разбор ошибки, обновление базы или приложение. Проверить значение command перед вызовом. | Исполнитель |
| `inspect_platform_reference` | `edt.inspect` | Найти функцию, тип, свойства и значения перечислений в справке версии платформы проекта. | Исполнитель |
| `java_compile_probe` | `edt.inspect` | Проверить фрагмент Java в доступном окружении компилятора. | Фильтр |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="delivery"></a>

## Сборка, загрузка и запуск 1С

Для выполнения требуется разрешённая тестовая база с проверенной привязкой. У `edt_runtime_host` в режиме `metadata` первый запуск может полностью обновить конфигурацию базы. Режим `external` использует внешний объект. Через `edt_runtime_execute` используется отдельная связка Vanessa и VAExtension.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `edt_external_build` <br>`action` → `build`, `cleanup` | `edt.edit` | Собрать EPF или ERF штатным механизмом EDT по проекту внешнего объекта. | Исполнитель |
| `edt_update_extension` | `edt.edit` | Полностью обновить конкретное расширение в привязанной базе через EDT. | Исполнитель |
| `update_infobase_status` | `edt.edit` | Проверить состояние обновления информационной базы. | — |
| `edt_update_control` <br>`action` → `list`, `status`, `cancel` | `edt.run` | Проверить фоновые обновления. Отмену подтвердить идентификатором обновления и хешем вопроса. | Фильтр |
| `edt_runtime_prepare` <br>`action` → `prepare`, `status`, `cleanup_preview`, `cleanup`<br>`intent` → `code`, `query`, `data`, `ui`, `scenario`<br>`engine` → `auto`, `native`, `testclient`, `vanessa`<br>`driver` → `direct`, `testpilot` | `edt.run` | Подготовить выбранный способ исполнения для конкретного проекта и base_uuid. Требуются совпадение с базой и ключ идемпотентности. | Фильтр |
| `edt_runtime_host` <br>`action` → `prepare`, `start`, `status`, `execute`, `result`, `stop`, `cleanup`, `cleanup_external_project`, `snapshots`<br>`mode` → `external`, `metadata`<br>`execution_mode` → `info`, `execute`, `query`, `external`, `batch` | `edt.run` | Подготовить и запустить собственный хост Native API для кода, запросов и пакетов. Нужна проверенная внешняя компонента. | Фильтр |
| `edt_runtime_execute` <br>`action` → `start`, `status`, `cancel`, `cleanup`<br>`mode` → `info`, `execute`, `query`, `external` | `edt.run` | Выполнить код, запрос или функцию внешнего объекта через настроенный профиль Vanessa и VAExtension. | Фильтр |
| `run_bsl_snippet` | `edt.edit` | Выполнить диагностический фрагмент BSL на собственной временной файловой базе с приёмником YAxUnit и квитанцией поставки. | Фильтр |
| `edt_development_run_start` | `edt.run` | Запустить проверку по профилю разработки на целевой базе. | — |
| `edt_development_run_status` | `edt.run` | Получить ход запуска, события и текущую точку проверки. | — |
| `edt_development_run_cancel` | `edt.run` | Запросить отмену конкретного запуска. | — |
| `edt_development_run_continue` | `edt.run` | Продолжить после просмотра снимка по идентификаторам текущего запуска и screenshot_sha256. | — |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="tests"></a>

## Тестовый клиент, печать, YAxUnit и Vanessa

**Как проверить печать.** Для `edt_ui_run` укажите `driver=testpilot` и выберите `sheet_assert` в шагах сценария. Для сверки укажите области и ожидаемые значения. При неполном чтении вывод о совпадении делать нельзя. Эталоны исполнителя задаются в поручении. У `edt_test_client` по умолчанию `direct`, у `edt_form_action` по умолчанию `transport=vanessa`. Доступные действия зависят от транспорта.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `edt_test_client` <br>`action` → `start`, `status`, `stop`, `cleanup`, `result`, `prepare_environment`, `environment_status`, `cleanup_environment`<br>`driver` → `direct`, `testpilot` | `edt.run` | Подготовить окружение Python, запустить свой тестовый клиент без Vanessa и проверить ход операции. Драйверы direct и testpilot. | Фильтр |
| `edt_form_state` <br>`transport` → `vanessa`, `testclient`<br>`view` → `elements`, `values`, `messages`, `element`, `windows`, `table`, `tooltip` | `edt.edit` | Снять состояние формы, таблицы или подсказки через выбранный транспорт. Для testclient нужен client_id. | Фильтр |
| `edt_form_action` <br>`transport` → `vanessa`, `testclient`<br>`steps[].action` → `open`, `close`, `input`, `command`, `table_read`, `table_select`, `table_add`, `table_set`, `wait`<br>`action` → `input`, `choose_value`, `command`, `tab`, `row`, `check`, `uncheck`, `open`, `close`, `batch`, `table_read`, `table_select`, `table_add`, `table_set`, `wait` | `edt.edit` | Выполнить действие по снимку формы. По умолчанию используется Vanessa, для собственного клиента задать transport=testclient. | Фильтр |
| `edt_ui_run` <br>`action` → `start`, `status`, `details`, `cancel`, `review_preview`, `review`, `cleanup_preview`, `cleanup`<br>`driver` → `direct`, `testpilot`, `web`<br>`steps[testpilot].action` → `open`, `close`, `input`, `select_value`, `activate`, `command`, `wait`, `table_add`, `table_read`, `table_select`, `sheet_assert`, `capture`<br>`steps[web].action` → `select_section`, `command`, `input`, `press`, `observe`<br>`steps[direct].action` → `open`, `close`, `input`, `command`, `table_read`, `table_select`, `table_add`, `table_set`, `wait` | `edt.run` | Выполнить сценарий в своём клиенте, проверить условия, получить снимки и протокол. Для web требуется веб-приложение. | Исполнитель<br>Фильтр |
| `author_yaxunit_tests` | `edt.edit` | Подготовить тесты YAxUnit для проекта. | — |
| `run_yaxunit_tests` | `edt.edit` | Выполнить выбранные тесты через установленный движок YAxUnit. Проверить число исполненных тестов и результаты. | Исполнитель |
| `debug_yaxunit_tests` | `edt.debug` | Запустить тесты YAxUnit с отладкой в подготовленном окружении. | — |
| `qa_inspect` <br>`command` → `explain_config`, `status`, `steps_search` | `edt.inspect` | Проверить настройки тестирования проекта, состояние среды и найти шаги сценария. | — |
| `qa_generate` <br>`command` → `init_config`, `migrate_config`, `compile_feature` | `edt.edit` | Создать или обновить настройки тестирования, собрать сценарий Gherkin из описания. | — |
| `qa_prepare_form_context` | `edt.edit` | Собрать сведения о форме для подготовки сценария. | — |
| `qa_plan_scenario` | `edt.edit` | Наметить проверку по доступному контексту и шагам. | — |
| `qa_validate_feature` | `edt.check` | Проверить сценарий и неизвестные шаги до исполнения. | — |
| `qa_run` | `edt.run` | Запустить сценарии тестирования с настройками проекта. | — |
| `edt_runner_profile` <br>`action` → `get`, `put` | `edt.run` | Прочитать или сохранить пути для автоматизации по проекту и профилю. | — |
| `edt_runner_prepare` | `edt.run` | Подготовить отдельную базу менеджера Vanessa по профилю или явным путям. Сначала проверить план. | — |
| `edt_runner_extension` | `edt.run` | Осмотреть или подготовить расширение client_mcp в выделенной базе менеджера Vanessa. | — |
| `edt_runtime_catalog` | `edt.run` | Узнать доступные действия и схемы подключённого сервера Vanessa MCP. | — |
| `edt_runtime_observe` | `edt.run` | Прочитать состояние клиента через доступную операцию Vanessa MCP. | — |
| `edt_runtime_action` | `edt.run` | Поставить в очередь действие или пакет через Vanessa MCP. Для повтора нужен тот же ключ идемпотентности. | — |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="debug"></a>

## Отладка, замеры и журналы

Для работы со стеком запустите сеанс отладки нужного приложения и дождитесь остановки. Для замера укажите конкретную цель. Анализ журналов и измерения времени инструментов доступны отдельно.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `edt_debug_configure` | `edt.debug` | Проверить или создать конфигурацию отладки по приложению проекта. По умолчанию выполняется dry_run. | — |
| `debug_status` | `edt.debug` | Узнать состояние отладки и остановок. | — |
| `edt_debug_inspect` | `edt.debug` | Изучить цели, потоки и кадры стека. Переменные доступны в выбранном остановленном потоке. | — |
| `set_breakpoint` | `edt.debug` | Установить точку останова в исходнике. | — |
| `remove_breakpoint` | `edt.debug` | Снять указанную точку останова. | — |
| `list_breakpoints` | `edt.debug` | Перечислить точки останова. | — |
| `edt_exception_breakpoint` <br>`scope` → `workspace`<br>`action` → `set`, `remove` | `edt.debug` | Настроить остановку по исключению в рабочей области. | — |
| `wait_for_break` | `edt.inspect` | Дождаться остановки отладчика в пределах заданного времени. | — |
| `get_variables` | `edt.debug` | Прочитать переменные выбранного кадра стека. | — |
| `evaluate_expression` | `edt.edit` | Вычислить выражение в остановленном контексте. Вызов функции может изменить данные. | — |
| `step` <br>`kind` → `into`, `over`, `out` | `edt.edit` | Выполнить шаг с заходом, с обходом или с выходом из метода. | — |
| `edt_run_to_line` | `edt.debug` | Продолжить остановленный поток до временной точки на строке. | — |
| `resume` | `edt.debug` | Продолжить выполнение после остановки. | — |
| `start_profiling` | `edt.edit` | Управлять замером производительности активной цели отладки. Указать приложение. | — |
| `get_profiling_results` | `edt.inspect` | Прочитать результат замера по UUID, проекту и отпечатку базы. | — |
| `get_1c_processes` | `edt.inspect` | Найти процессы 1С. | — |
| `get_infobase_locks` | `edt.inspect` | Проверить блокировки информационной базы. | — |
| `query_event_log` | `edt.inspect` | Отобрать события журнала регистрации. Для автономного сервера нужна привязка приложения. | — |
| `tail_edt_logs` | `edt.inspect` | Прочитать последние записи журналов EDT. | — |
| `edt_process_snapshot` <br>`action` → `list`, `snapshot` | `edt.edit` | Найти окна процессов 1С или EDT и получить снимок через Windows PrintWindow. Нужен доступ к выбранному окну. | — |
| `edt_agent_metrics` | `edt.status` | Узнать число вызовов, ошибки, длительность и объёмы данных в текущем процессе. | — |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="tasks"></a>

## Поручения, фоновые задания и результаты

Для фонового задания различайте окончание операции и проверку результата в базе. При потере ответа запросите состояние по сохранённому идентификатору. Инструменты `gsd_*` видны при включённом GSD, на Windows нужны нативный адаптер x64 и JNA. Вызов GSD через MCP требует инициализированного сеанса и явного `project_path` открытого проекта.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `agent_worker` <br>`action` → `submit`, `status`, `result`, `release_notes`, `cancel`, `list`, `audit`, `answer`, `checkpoint`, `resume`<br>`specification.profile` → `code`, `explore`, `qa`, `metadata`<br>`specification.execution_mode` → `embedded`, `external` | `edt.edit` | Поставить ограниченное поручение, проверить статус и результат, ответить на вопрос, провести аудит или продолжить после паузы. Требуется отдельный хост исполнителя. | Фильтр |
| `edt_operation_status` | `edt.task` | Проверить ход фоновой операции по job_id. Для запуска клиента смотреть progress.client_id и progress.stage. | Фильтр |
| `edt_result` | `edt.task` | Прочитать пропущенные части большого ответа по details_id до истечения срока хранения. | Фильтр |
| `edt_task_session` <br>`action` → `open`, `status`, `close`, `attach`, `verify_client`, `resume` | `edt.task` | Открыть или восстановить сеанс задачи с зафиксированной базой, проектом и профилем. Привязать созданные ресурсы. | Фильтр |
| `edt_task_step` <br>`action` → `call`, `status`, `verify`<br>`tool` → `edt_check`, `edt_form_state`, `edt_form_action`, `edt_runtime_host`, `edt_test_data`, `edt_data_assert`<br>`expect.kind` → `window_equals`, `element_contains`, `element_not_contains`, `messages_contains`, `messages_empty` | `edt.task` | Исполнить один именованный шаг, запросить состояние или проверить условие результата. | Фильтр |
| `edt_task_batch` <br>`action` → `advance`, `status`<br>`steps[].tool` → `edt_check`, `edt_form_state`, `edt_form_action`, `edt_data_assert` | `edt.task` | Продвинуть согласованную последовательность шагов по ключам пакета и отдельных действий. | Фильтр |
| `edt_task_wait` <br>`kind` → `run`, `form`, `form_change`, `operation`<br>`expect.kind` → `window_equals`, `element_contains`, `element_not_contains`, `messages_contains`, `messages_empty` | `edt.task` | Дождаться события запуска, операции или состояния формы. Требуется действующий сеанс задачи. | Фильтр |
| `edt_task_report` | `edt.task` | Собрать сводку изменений, проверок и сохранённых свидетельств по проекту без повторного запуска. | Фильтр |
| `edt_task_cleanup` <br>`action` → `preview`, `apply` | `edt.task` | Получить и применить план освобождения собственных ресурсов задачи в порядке зависимостей. | Фильтр |
| `gsd_get_state` | `edt.status` | Прочитать состояние цикла GSD в открытом проекте. | GSD |
| `gsd_record_decision` | `edt.edit` | Сохранить принятое решение в текущем цикле GSD. | GSD |
| `gsd_create_plan` | `edt.edit` | Записать цель, критерии приёмки, задачи и очередность GSD. | GSD |
| `gsd_update_task` | `edt.edit` | Изменить состояние задачи GSD с проверкой редакции. | GSD |
| `gsd_record_evidence` | `edt.edit` | Зафиксировать свидетельство и указать, как оно получено. | GSD |
| `gsd_record_verification_outcome` | `edt.edit` | Отметить результат проверки GSD. | GSD |
| `gsd_record_shipment` | `edt.edit` | Записать состояние поставки. Сама запись ничего не публикует. | GSD |
| `gsd_transition` <br>`target_phase` → `DISCOVERY`, `PLANNING`, `EXECUTING`, `VERIFYING`, `SHIPPING`, `CLOSED` | `edt.edit` | Перевести текущий цикл GSD на разрешённый этап. | GSD |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="worker"></a>

## Что доступно исполнителю

`agent_worker` управляет поручениями на выделенном хосте с `codepilot.worker.enabled=true` и заданным `codepilot.worker.projectRoot`. Для запуска выбирают профиль `code`, `explore`, `qa` или `metadata`. Для работы с поставкой проверьте [условия доставки](../agent-bridge/WORKER-DELIVERY.md).

В `specification.allowed_tools` перечисляют имена явно. `ask_architect` обязателен и доступен только внутри поручения. Остальные имена ниже — верхняя граница выбора. Профиль `explore` ограничен чтением. Для действий с изменением состояния родитель должен иметь соответствующие права. `checkpoint` требует отдельного хоста без графического интерфейса.

| Что разрешено назначить | Ограничения поручения |
| --- | --- |
| `ask_architect` | Передать вопрос архитектору. Ответ привязан к поручению. |
| `read_file`, `edit_file`, `write_file`, `bsl_get_method_body`, `bsl_module_exports` | Только назначенные входы, разрешённые записи и открытая для чтения область. Родительская конфигурация доступна для чтения. |
| `edt_search_in_code`, `scan_metadata_index`, `edt_metadata_details`, `edt_find_references`, `validate_query`, `inspect_form_layout` | Для поиска задать semantic_read_projects или область назначенных объектов согласно виду операции. |
| `skill`, `inspect_platform_reference`, `get_diagnostics` | Материалы навыка закреплены хешами. Диагностика ограничена project, file и module. |
| `edt_validate_request`, `create_metadata`, `add_metadata_child`, `update_metadata`, `create_form`, `mutate_form_model`, `ensure_module_artifact` | Только разрешённые объекты и выходные файлы. Валидатор принимает назначенную операцию изменения. |
| `extension_manage`, `dcs_manage`, `edt_spreadsheet` | Для расширения только adopt и set_state с родительским проектом. Для СКД действуют назначенные цели. Для таблицы нужен Template.mxlx в metadata_outputs и хеш предпросмотра при записи. |
| `edt_diagnostics`, `edt_update_extension`, `edt_external_build` | Пустой объект аргументов. Цель задаёт хост. При управляемой доставке через `assignment.delivery` для основной конфигурации нужны `native_configuration`, `edt_diagnostics` с `update_infobase` и YAxUnit. Для расширения нужны `native_extension` и `edt_update_extension`. Сборка требует `external_artifact_fqn`. |
| `run_yaxunit_tests` | Укажите непустое подмножество назначенных тестов. Произвольная смена фильтров или запуск всех тестов без отбора исключены. Для проверки уже доставленной редакции укажите `assignment.expected_delivery` и назначьте `run_yaxunit_tests` или `edt_ui_run`. Совмещать `expected_delivery` с `delivery` нельзя. |
| `edt_ui_run` | При управляемой доставке расширения достаточно одних UI-сценариев, если `assignment.ui_execution.target=parent`, назначены сценарии и `assignment.tests=[]`. В этом случае `run_yaxunit_tests` не назначают. Аргументы вызова — `case_name`, `idempotency_key` и `steps`. Хост задаёт `direct` или `testpilot`. Эталоны поддерживает `testpilot`. |

Контракт поручения, подбор контекста и продолжение после лимита описаны в [WORKER-CONTEXT.md](../agent-bridge/WORKER-CONTEXT.md). Режимы `embedded` и `external` сохраняют границы задачи. Включение одной команды не открывает остальные.


<a id="chat"></a>

## Чат EDT и инструменты агента

В окне **Чат ИИ** можно выбрать проект, подключение, модель и профиль, проверить соединение, приложить файл, отправить или остановить запрос, открыть новую беседу или отдельное окно. Доступны инициализация памяти проекта, применение кода, сжатие контекста и очистка чата. Кнопка **Правки** открывает историю изменений и вопросы архитектору. Инструменты редактора ниже требуют открытого рабочего окна EDT. Если команда меняет вид окна или открывает вкладку, учитывайте действия пользователя.

| Операция и параметры выбора | MCP | Назначение | Условия |
| --- | --- | --- | --- |
| `edt_capabilities` | `edt.inspect` | Найти зарегистрированные команды и запросить их схемы. Состав выдачи хоста уточнять через edt.help. | — |
| `discover_tools` | `edt.edit` | Найти инструменты по категории и описанию. | — |
| `skill` | `edt.edit` | Открыть материалы доступного навыка. В поручении доступны только закреплённые версии. | Исполнитель |
| `remember_fact` | `edt.edit` | Сохранить факт, решение или наблюдение в памяти проекта. | — |
| `delegate_to_agent` <br>`agentType` → `auto`, `init`, `code`, `metadata`, `qa`, `dcs`, `extension`, `recovery`, `plan`, `explore`, `orchestrator` | `edt.edit` | Передать подзадачу агенту выбранного направления. Нужны разрешение на делегирование и модель. | — |
| `task` <br>`profile` → `auto`, `explore`, `plan`, `init`, `build`, `code`, `metadata`, `qa`, `dcs`, `extension`, `recovery`, `orchestrator` | `edt.edit` | Запустить многошаговую подзадачу с выбранным профилем или автоматическим выбором. Нужен доступ к модели. | — |
| `edt_window` <br>`action` → `state`, `minimize`, `restore` | `edt.edit` | Узнать состояние, свернуть или восстановить окно EDT. | Окно |
| `edt_editor_list` | `edt.inspect` | Перечислить открытые редакторы и получить их идентификаторы. | Окно |
| `edt_editor_open` | `edt.inspect` | Открыть объект или исходник в редакторе EDT. | Окно |
| `edt_editor_view` <br>`mode` → `state`, `maximize`, `restore` | `edt.edit` | Проверить состояние области редактора, развернуть или восстановить её. | Окно |
| `edt_editor_regions` | `edt.edit` | Найти области внутри редактора. | Окно |
| `edt_editor_scroll` <br>`axis` → `vertical`, `horizontal`<br>`operation` → `by`, `page`, `start`, `end` | `edt.edit` | Прокрутить указанную область редактора. | Окно |
| `edt_editor_tabs` | `edt.inspect` | Получить список внутренних вкладок редактора. | Окно |
| `edt_editor_select_tab` | `edt.inspect` | Выбрать вкладку редактора по идентификатору. | Окно |
| `edt_editor_snapshot` | `edt.inspect` | Снять изображение открытого редактора. | Окно |
| `edt_editor_capture_batch` | `edt.edit` | Последовательно открыть редакторы, снять изображения и закрыть созданные вкладки. | Окно |
| `edt_editor_close` | `edt.edit` | Закрыть выбранный редактор. Сначала проверить принадлежность вкладки и несохранённые изменения. | Окно |

[К разделам](#справочник-операций-edt-dark-factory)

<a id="menus"></a>

## Команды, меню и окна EDT

Команды Eclipse вызываются в самой EDT. Название меню в русской локализации — **1C Copilot**. Пункты для работы с кодом требуют активного редактора и подходящего выделения. Команды, которые отправляют запрос в чат, зависят от подключения модели.

| Команда EDT | Где искать | Что делает |
| --- | --- | --- |
| Открыть чат ИИ<br>`com.codepilot1c.ui.commands.OpenChat` | Главное меню, Панель, Редактор<br>`Ctrl+Shift+V` | Открывает чат в рабочем окне. |
| Открыть терминал<br>`com.codepilot1c.ui.commands.OpenTerminal` | Главное меню | Открывает системную оболочку в терминале Eclipse. |
| Объяснить код<br>`com.codepilot1c.ui.commands.ExplainCode` | Главное меню, Редактор, Проводник, файл BSL | Передаёт выбранный код для объяснения. |
| Оптимизировать запрос<br>`com.codepilot1c.ui.commands.OptimizeQuery` | Главное меню, Редактор | Отправляет выделенный текст запроса в чат за рекомендациями. Для проверки запроса по модели используйте `validate_query`. |
| История строки BSL<br>`com.codepilot1c.ui.commands.LineHistory` | Редактор | Показывает происхождение строки BSL в Git и доступные связи с поставкой. |
| Сгенерировать код<br>`com.codepilot1c.ui.commands.GenerateCode` | Главное меню, Редактор | Запрашивает код по описанию. |
| Исправить код<br>`com.codepilot1c.ui.commands.FixCode` | Главное меню, Редактор<br>`Shift+Alt+F` | Просит модель исправить выделенный фрагмент. |
| Проверить код<br>`com.codepilot1c.ui.commands.CriticiseCode` | Главное меню, Редактор<br>`Shift+Alt+R` | Запрашивает ревью выбранного кода. |
| Добавить код<br>`com.codepilot1c.ui.commands.AddCode` | Главное меню, Редактор<br>`Shift+Alt+A` | Помогает дополнить код в позиции курсора. |
| Сгенерировать комментарии<br>`com.codepilot1c.ui.commands.GenerateDocComments` | Главное меню, Редактор<br>`Shift+Alt+D` | Создаёт описание метода. |
| Диагностики EDT (отладка)<br>`com.codepilot1c.ui.commands.DumpEdtDiagnostics` | Зарегистрирована без пункта меню | Собирает отладочные сведения о маркерах и аннотациях редактора. |
| Вход / регистрация<br>`com.codepilot1c.ui.commands.Register` | Главное меню | Открывает вход или регистрацию учётной записи. |
Сочетания приведены для Windows при стандартной раскладке команд Eclipse. Для контекстного меню редактора есть обычное и резервное объявление. Поэтому у `OptimizeQuery` три ссылки на одно действие, включая главное меню.

### Окна и настройки

| Окно | Назначение |
| --- | --- |
| Чат ИИ<br>`com.codepilot1c.ui.views.ChatView` | Беседа, подключение модели и просмотр правок. |
| Граф агента<br>`com.codepilot1c.ui.views.GraphStudioView` | Просмотр графа агента. |
| Инспектор памяти<br>`com.codepilot1c.ui.views.MemoryInspectorView` | Просмотр памяти. |
| Табличное объединение<br>`com.codepilot1c.ui.spreadsheetMerge` | Просмотр и разрешение различий в табличном документе. |

В редакторе макета доступны действия панели — `Объединение макета`, `Сохранить в план`, `Сохранить и вернуться к сравнению`, `Подсветка`, `Предыдущее отличие`, `Следующее отличие`, `Объединить независимые изменения`, `Взять текущее`, `Взять источник`, `Подтвердить результат`, `Сбросить результат`, `Закрыть табличный редактор`.

В настройках EDT откройте **1C Copilot**. Страницы и их идентификаторы приведены ниже. Последняя строка открывается из свойств проекта.

| Страница | Идентификатор |
| --- | --- |
| 1C Copilot | `com.codepilot1c.ui.preferences.VibePreferencePage` |
| Промпты | `com.codepilot1c.ui.preferences.PromptsPreferencePage` |
| Аккаунт CodePilot | `com.codepilot1c.ui.preferences.AccountPreferencePage` |
| Аккаунт ChatGPT | `com.codepilot1c.ui.preferences.CodexAccountPreferencePage` |
| Провайдеры LLM | `com.codepilot1c.ui.preferences.ProvidersPreferencePage` |
| Скиллы | `com.codepilot1c.ui.preferences.SkillsPreferencePage` |
| Профили агентов | `com.codepilot1c.ui.preferences.ProfilesPreferencePage` |
| MCP Серверы | `com.codepilot1c.ui.preferences.McpServersPreferencePage` |
| MCP Хост | `com.codepilot1c.ui.preferences.McpHostPreferencePage` |
| Память проекта | `com.codepilot1c.ui.preferences.CodeMdPreferencePage` |
| QA / Vanessa Automation | `com.codepilot1c.ui.properties.QaProjectPropertyPage` |
В разделе **MCP Хост** задают доступ внешних агентов к EDT. **MCP Серверы** подключают внешние инструменты к плагину. Набор таких подключений индивидуален. В строке состояния есть отдельный элемент `com.codepilot1c.ui.statusbar`.

Чат получает доступные статические определения, затем учитывает стандартные правила разработки, глобальные запреты и необходимость подтверждения. Для самостоятельного запуска агента через `AgentRunner` дополнительно проверяется точное имя в списке профиля. При включённой отложенной загрузке часть инструментов появляется по мере необходимости.


<a id="limits"></a>

## Границы описи и проверка версии

Опись привязана к исходникам `7446346` и установочному ZIP `1.4.0.20261216-update01`. Проверены конструкторы реестра, обе точки расширения, аннотации скомпилированных классов, схемы выбора действий и команды Eclipse. Суммарное число регистраций совпадает с ответом установленного экземпляра. Новые подключения сторонних серверов меняют фактическую выдачу.

При проверке кандидата в EDT с компонентом сравнения 29 проверили сохранение и применение результата MXLX, сохранность соседней ячейки, исходной стороны и работу с BSL. Для `OptimizeQuery` сверены регистрация, локализация, обработчик и ссылки меню. Полного испытания всех комбинаций параметров, моделей и прав эта опись не заменяет.

Если имя не находится, сначала проверьте `edt.help` и конфигурацию хоста. Например, `edt_infobase_identity` встречается в списках профилей, однако отдельная команда с таким именем в этой версии не зарегистрирована. Для проверки состояния и идентичности поставки смотрите `edt_infobase_state`. Имена `edt_launch_app` и `edt_update_infobase` относятся к внутренним реализациям. Внешний вызов идёт через `edt_diagnostics` с `command=launch_app` или `command=update_infobase`.

[К разделам](#справочник-операций-edt-dark-factory) · [На главную](../README.md)
