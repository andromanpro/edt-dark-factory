# Проверка сборки на Windows

Команды выполняются из корня исходников. Для автономной группы нужны Git в PATH, Python 3.14 и пакеты из `tools/requirements-test.txt`. Рабочий каталог для отчётов должен быть новым.

```powershell
py -3.14 -m pip install -r tools/requirements-test.txt
py -3.14 -B -X utf8 -m pytest -q -p no:cacheprovider
```

В выборку входят и файлы с окончанием `-test.py`. Если локальный SDK DSH установлен, задайте `DSH_TEST_MANIFEST` с путём к его проверенному манифесту. Без этого файла группа DSH помечается как пропущенная. Автономным тестам не нужны GUI, токены провайдеров, производственные базы и сетевые обращения к моделям.

Для настоящей приёмки основной конфигурации укажите `EDT_ACCEPTANCE_STAND` с путём к доверенной оснастке, содержащей `run_gui_stand.py`, `eclipse-ui-probe/run_probe.py` и `eclipse-ui-probe/verify_ui_acceptance.py`. При отсутствии переменной применяется путь прежнего стенда. Модули загружаются только при обращении к соответствующим операциям.

## Квалификация плагина

В следующих командах `$build` обозначает каталог сборки с build.json, `$java` и `$edt` указывают на JDK и EDT из дистрибутива сборки. `$reports` — новый каталог результатов.

```powershell
py -3.14 -B tools/verify-worker-candidate.py --build $build --java-home $java --edt-home $edt --output "$reports/qualified"
py -3.14 -B tools/test-supplemental.py --build $build --java-home $java --output "$reports/additional"
```

Дополнительный набор обнаруживает тестовые классы вне штатного перечня. Профили метрик и хранения выбора чата запускаются в отдельных JVM. Чтобы проверить две группы SWT, запустите на отдельном рабочем столе с параметром `--native-swt`. В отчёте явно указаны пропуски.

Перед установкой сверьте архив с отчётом и обязательными классами. После установки повторите проверку, передав фактический каталог EDT и контракты запущенного экземпляра.

```powershell
py -3.14 -B tools/verify_installed.py --archive $zip --qualification "$reports/qualified/result.json" --output "$reports/package.json"
py -3.14 -B tools/verify_installed.py --archive $zip --qualification "$reports/qualified/result.json" --edt-home $installed --contracts $contracts --output "$reports/installed.json"
```

Проверка рассчитана на автономную установку Windows с локальным p2. В `$contracts` передайте объект JSON, где ключом служит имя операции из OPERATIONS в verify_installed.py, а значением — разобранный ответ `edt.help` с полями entry и contract. Получайте ответы с одного экземпляра сразу после запуска. Для подтверждения связи экземпляра с установкой отдельно сверьте путь процесса, порт и версию. Успех проверки архива ещё не доказывает, что команды работоспособны. Проверьте обновление с предыдущей версии, семантические операции на копии и реальное состояние тестовой базы.
