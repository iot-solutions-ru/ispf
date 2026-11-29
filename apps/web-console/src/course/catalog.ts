import type { CourseModule, LocalizedText } from "./types";

function L(en: string, ru: string): LocalizedText {
  return { en, ru };
}

/**
 * Interactive platform textbook.
 * Every step can open a live console surface or an in-platform doc window.
 */
export const COURSE_MODULES: CourseModule[] = [
  // ── Start ─────────────────────────────────────────────────────────────
  {
    id: "m01-welcome",
    track: "start",
    title: L("Sample cluster", "Учебный кластер"),
    summary: L(
      "Put a working sample on the tree: three sensors, a logic hub, two screens, an alarm.",
      "Поставим рабочий пример на дерево: три датчика, узел с расчётами, два экрана, тревога.",
    ),
    docs: ["virt-cluster", "learn", "getting-started"],
    steps: [
      {
        id: "w1",
        title: L("What this book is", "Зачем эта книга"),
        body: L(
          "This panel is a textbook inside the console. Drag it, minimize it, poke around the tree, come back. We start from a small working sample, then go layer by layer.",
          "Эта панель — учебник внутри консоли. Её можно отодвинуть, свернуть, полазить по дереву и вернуться. Начинаем с маленького рабочего примера, дальше — слой за слоем.",
        ),
        docSlug: "learn",
        docLabel: L("Open the learning guide", "Открыть учебное руководство"),
      },
      {
        id: "w2",
        title: L("Install the sample", "Поставить пример"),
        body: L(
          "One button creates three virtual sensors, a logic hub, overview and detail screens, an alarm, and the Platform operator app. Safe to press again.",
          "Одна кнопка создаёт три учебных датчика, узел с расчётами, обзорный и детальный экраны, тревогу и приложение Platform для оператора. Можно нажать снова — дерево не сломается.",
        ),
        action: { type: "install-virt-cluster" },
        actionLabel: L("Install sample cluster", "Поставить учебный кластер"),
        docSlug: "virt-cluster",
        docLabel: L("What the sample installs", "Что ставит пример"),
        hint: L(
          "If the button fails, check that you are signed in as admin or developer.",
          "Если кнопка ругается — проверьте, что вы вошли как admin или developer.",
        ),
      },
      {
        id: "w3",
        title: L("Open the logic hub", "Откройте узел логики"),
        body: L(
          "Path: devices → virt-cluster → hub. Formulas copy each sensor’s sine into member1Sine…member3Sine. clusterError is true when all three sines are above zero.",
          "Путь: devices → virt-cluster → hub. Формулы копируют синус каждого датчика в member1Sine…member3Sine. clusterError становится истиной, когда все три синуса больше нуля.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.devices.virt-cluster.hub",
        },
        actionLabel: L("Open the hub", "Открыть узел логики"),
      },
      {
        id: "w4",
        title: L("Watch live numbers", "Живые цифры"),
        body: L(
          "Open the overview screen. Values should move. A row click later opens the detail screen for that device.",
          "Откройте обзорный экран. Цифры должны меняться. Клик по строке потом откроет детальный экран этого устройства.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.dashboards.virt-cluster-overview",
        },
        actionLabel: L("Open overview", "Открыть обзор"),
      },
    ],
  },

  // ── Model ─────────────────────────────────────────────────────────────
  {
    id: "m02-tree",
    track: "model",
    title: L("Object tree", "Дерево объектов"),
    summary: L(
      "Everything lives under root.platform as a dotted path.",
      "Всё живёт под root.platform — адреса через точку.",
    ),
    docs: ["object-model", "glossary", "architecture"],
    steps: [
      {
        id: "t1",
        title: L("One address space", "Одно адресное пространство"),
        body: L(
          "Sensors, screens, alarms, and apps are nodes of one tree. A path like root.platform.devices.dev-01 is that node’s address — not a file path, not a URL.",
          "Датчики, экраны, тревоги и приложения — узлы одного дерева. Путь вроде root.platform.devices.dev-01 — адрес узла, не путь к файлу и не URL.",
        ),
        action: { type: "open-workspace", tab: "explorer" },
        actionLabel: L("Open Explorer", "Открыть исследователь"),
        docSlug: "object-model",
        docLabel: L("Object model", "Модель объектов"),
      },
      {
        id: "t2",
        title: L("What a node holds", "Что лежит на узле"),
        body: L(
          "A node can carry variables (typed values), events, functions, and calculation rules. Click a folder or device and look at the tabs on the right.",
          "На узле бывают переменные (типизированные значения), события, функции и правила расчёта. Выберите папку или устройство и посмотрите вкладки справа.",
        ),
        action: { type: "open-path", path: "root.platform.devices" },
        actionLabel: L("Open Devices", "Открыть папку устройств"),
      },
      {
        id: "t3",
        title: L("Search the whole tree", "Поиск по всему дереву"),
        body: L(
          "The search box above the tree searches the whole server tree, not only folders you already expanded.",
          "Поиск над деревом ищет по всему серверу, а не только по уже раскрытым папкам.",
        ),
      },
    ],
  },
  {
    id: "m03-devices",
    track: "model",
    title: L("Devices and drivers", "Устройства и драйверы"),
    summary: L(
      "DEVICE nodes talk to equipment. The driver polls and writes variables.",
      "Узлы DEVICE говорят с оборудованием. Драйвер опрашивает и пишет переменные.",
    ),
    docs: ["drivers", "lab-without-plc"],
    steps: [
      {
        id: "d1",
        title: L("What DEVICE means", "Что значит DEVICE"),
        body: L(
          "DEVICE is I/O and telemetry: Modbus, MQTT, OPC UA, the virtual simulator. Plant-wide calculations do not belong here.",
          "DEVICE — это ввод-вывод и телеметрия: Modbus, MQTT, OPC UA, учебный симулятор. Общестанционные расчёты сюда не кладут.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.devices.virt-cluster.dev-01",
        },
        actionLabel: L("Open a sample device", "Открыть учебный датчик"),
        docSlug: "drivers",
        docLabel: L("Drivers guide", "Про драйверы"),
      },
      {
        id: "d2",
        title: L("Driver and poll", "Драйвер и опрос"),
        body: L(
          "Check driver id, poll interval, and auto-start. After start the status should become RUNNING. If it stays STOPPED or ERROR — open the driver log, not the dashboard.",
          "Смотрите идентификатор драйвера, интервал опроса и автозапуск. После старта статус — RUNNING. Если STOPPED или ERROR — смотрите журнал драйвера, а не экран.",
        ),
      },
      {
        id: "d3",
        title: L("Variables from the field", "Переменные с поля"),
        body: L(
          "On the Variables tab, sineWave / sawtoothWave / triangleWave are written by the virtual driver about every two seconds.",
          "На вкладке переменных sineWave / sawtoothWave / triangleWave пишет драйвер virtual примерно раз в две секунды.",
        ),
      },
    ],
  },
  {
    id: "m04-logic",
    track: "model",
    title: L("Logic is not a device", "Логика — не устройство"),
    summary: L(
      "Orchestration and twin logic live on SINGLETON or INSTANCE hubs.",
      "Логика станции и двойников — на SINGLETON или INSTANCE.",
    ),
    docs: ["application-principles", "blueprints", "platform-logic", "anti-patterns"],
    steps: [
      {
        id: "l1",
        title: L("The hard rule", "Жёсткое правило"),
        body: L(
          "Never put application or twin logic on ObjectType.DEVICE. A device is a driver and tags. Logic lives on a dedicated hub.",
          "Никогда не кладите прикладную логику на ObjectType.DEVICE. Устройство — драйвер и теги. Логика — на отдельном узле логики.",
        ),
        docSlug: "application-principles",
        docLabel: L("Application principles", "Принципы приложений"),
      },
      {
        id: "l2",
        title: L("SINGLETON vs INSTANCE", "SINGLETON и INSTANCE"),
        body: L(
          "One central controller for the whole solution → SINGLETON. Many identical units (stores, boiler houses) → INSTANCE blueprint stamped many times. MIXIN adds a shared set of tags to existing nodes.",
          "Один центральный контроллер на всё решение → SINGLETON. Много одинаковых объектов (магазины, котельные) → шаблон INSTANCE, размноженный много раз. MIXIN добавляет общий набор тегов к уже существующим узлам.",
        ),
        action: { type: "open-path", path: "root.platform.singleton-blueprints" },
        actionLabel: L("Open singleton blueprints", "Открыть шаблоны SINGLETON"),
        docSlug: "blueprints",
        docLabel: L("Blueprints", "Шаблоны"),
      },
      {
        id: "l3",
        title: L("Sample hub", "Учебный узел логики"),
        body: L(
          "In the sample cluster the hub under virt-cluster is the logic host: it reads devices and computes clusterError.",
          "В учебном кластере узел логики virt-cluster — носитель логики: читает устройства и считает clusterError.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.devices.virt-cluster.hub",
        },
        actionLabel: L("Open the hub", "Открыть узел логики"),
      },
    ],
  },

  // ── Compute ───────────────────────────────────────────────────────────
  {
    id: "m05-bindings",
    track: "compute",
    title: L("Formulas and bindings", "Формулы и правила"),
    summary: L(
      "Binding rules recalculate when inputs change — CEL and helpers.",
      "Правила пересчитываются при изменении входов — CEL и готовые функции.",
    ),
    docs: ["bindings", "expression-language"],
    steps: [
      {
        id: "b1",
        title: L("What a binding is", "Что такое правило"),
        body: L(
          "A binding is a formula on a node. It can run when a variable changes, on an event, or on a timer. The result writes into a target variable.",
          "Правило — формула на узле. Срабатывает при изменении переменной, по событию или по таймеру. Результат пишется в целевую переменную.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.devices.virt-cluster.hub",
        },
        actionLabel: L("Open hub with rules", "Открыть узел логики с правилами"),
        docSlug: "bindings",
        docLabel: L("Bindings", "Правила"),
      },
      {
        id: "b2",
        title: L("Read from another path", "Чтение с другого пути"),
        body: L(
          "Sample rules use read(\"root.platform.devices.virt-cluster.dev-01/sineWave\") and write into member1Sine. Same pattern for the other devices.",
          "В примере: read(\"…dev-01/sineWave\") пишет в member1Sine. То же для остальных устройств.",
        ),
        docSlug: "expression-language",
        docLabel: L("Expression language", "Язык выражений"),
      },
      {
        id: "b3",
        title: L("Stop-loss", "Защита от циклов"),
        body: L(
          "The engine limits pass count (8) and depth (16) so write↔activate loops cannot hang the server. Prefer one owner per variable.",
          "Движок ограничивает число проходов (8) и глубину (16) — циклы запись↔активация не повесят сервер. У переменной лучше один владелец.",
        ),
      },
    ],
  },
  {
    id: "m13-functions",
    track: "compute",
    title: L("Object functions and BFF", "Функции объекта"),
    summary: L(
      "Functions on a hub are how screens and external UIs call the backend.",
      "Функции на узле логики — как экраны и внешний UI вызывают серверную логику.",
    ),
    docs: ["object-functions", "applications", "api"],
    steps: [
      {
        id: "f1",
        title: L("Functions live on the hub", "Функции живут на узле логики"),
        body: L(
          "Script and SQL functions hang on SINGLETON/INSTANCE nodes — not on DEVICE. Operator screens and React ui-packs call them through POST /api/v1/bff/invoke.",
          "Скриптовые и SQL-функции висят на SINGLETON/INSTANCE, не на DEVICE. Экраны оператора и свой интерфейс вызывают их через /api/v1/bff/invoke.",
        ),
        docSlug: "object-functions",
        docLabel: L("Object functions", "Функции объекта"),
      },
      {
        id: "f2",
        title: L("Where you will see them", "Где вы их увидите"),
        body: L(
          "After you install Building HVAC or MES Reference from the catalog, open the hub blueprint and look at the Functions tab — listZones / listOrders style APIs.",
          "После установки Building HVAC или MES Reference из каталога откройте шаблон узла логики и вкладку «Функции» — там вызовы вроде listZones / listOrders.",
        ),
        action: { type: "open-path", path: "root.platform.singleton-blueprints" },
        actionLabel: L("Open singleton blueprints", "Открыть шаблоны SINGLETON"),
      },
      {
        id: "f3",
        title: L("Do not invent REST for every screen", "Не плодите отдельный HTTP API на каждый экран"),
        body: L(
          "For product UIs, prefer BFF invoke on the hub. New domain Java in ispf-server is almost never the right first move.",
          "Для экранов приложения вызывайте функции узла логики. Свой Java в сервере платформы почти никогда не первый шаг.",
        ),
        docSlug: "applications",
        docLabel: L("Applications API", "Приложения"),
      },
    ],
  },
  {
    id: "m06-history",
    track: "compute",
    title: L("History and trends", "История и тренды"),
    summary: L(
      "Turn history on a variable to store samples and draw charts.",
      "Включите историю на переменной — появятся выборки и графики.",
    ),
    docs: ["variable-history", "historian-tiers"],
    steps: [
      {
        id: "h1",
        title: L("historyEnabled", "Включение истории"),
        body: L(
          "Charts stay empty until history is enabled on the variable. The sample cluster turns it on for the three wave variables.",
          "График пустой, пока на переменной не включена история. В учебном кластере она уже включена на трёх волновых переменных.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.devices.virt-cluster.dev-01",
        },
        actionLabel: L("Open a sample device", "Открыть учебный датчик"),
        docSlug: "variable-history",
        docLabel: L("Variable history", "История переменных"),
      },
      {
        id: "h2",
        title: L("Where samples live", "Где лежат выборки"),
        body: L(
          "On the local profile, samples go to the H2 file under data/ispf-local. Production often uses PostgreSQL/Timescale and optional ClickHouse. Use platform buckets for rollups — do not hand-roll event granules.",
          "В профиле local выборки пишутся в файл H2 (data/ispf-local). В бою чаще PostgreSQL/Timescale и при необходимости ClickHouse. Агрегаты — через корзины платформы, не самодельными «гранулами» событий.",
        ),
        docSlug: "historian-tiers",
        docLabel: L("Historian tiers", "Где хранится история"),
      },
      {
        id: "h3",
        title: L("Detail charts", "Графики на детальном экране"),
        body: L(
          "Open the detail dashboard and pick a device row on the overview — charts bind to the selected device.",
          "Откройте детальный экран и выберите строку устройства на обзоре — графики привязаны к выбранному устройству.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.dashboards.virt-cluster-detail",
        },
        actionLabel: L("Open detail screen", "Открыть детальный экран"),
      },
    ],
  },
  {
    id: "m07-alarms",
    track: "compute",
    title: L("Alarms", "Тревоги"),
    summary: L(
      "Alert rules watch variables and raise events for the shift.",
      "Правила тревог следят за переменными и поднимают события для смены.",
    ),
    docs: ["automation"],
    steps: [
      {
        id: "a1",
        title: L("Sample alert", "Учебная тревога"),
        body: L(
          "virt-cluster-error watches hub.clusterError. On a rising edge it fires virtClusterError with HIGH priority.",
          "Тревога virt-cluster-error смотрит hub.clusterError. По фронту поднимает событие virtClusterError с приоритетом HIGH.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.alert-rules.virt-cluster-error",
        },
        actionLabel: L("Open the alert rule", "Открыть правило тревоги"),
        docSlug: "automation",
        docLabel: L("Automation", "Автоматизация"),
      },
      {
        id: "a2",
        title: L("Alarm strip", "Полоса аварий"),
        body: L(
          "On the operator app the alarm strip sits at the top — it is not a widget on the admin dashboard. Open the shift screen to see it.",
          "В приложении оператора полоса аварий сверху — это не виджет экрана в админке. Откройте экран смены, чтобы увидеть её.",
        ),
        action: { type: "open-operator", appId: "platform" },
        actionLabel: L("Open operator screen", "Открыть экран оператора"),
      },
      {
        id: "a3",
        title: L("Event journal", "Журнал событий"),
        body: L(
          "System → Event journal shows fires. Keep MQTT event journaling off unless you really need audit plus retention.",
          "Система → журнал событий показывает срабатывания. Журнал MQTT-событий лучше не включать без нужды в аудите и политике хранения.",
        ),
        action: { type: "open-system-tab", tab: "events" },
        actionLabel: L("Open event journal", "Открыть журнал событий"),
      },
    ],
  },
  {
    id: "m14-workflows",
    track: "compute",
    title: L("BPMN workflows", "Процессы (BPMN)"),
    summary: L(
      "When an alarm is not enough — tasks, escalations, multi-step reactions.",
      "Когда одной тревоги мало — задачи, эскалации, многошаговая реакция.",
    ),
    docs: ["workflows", "automation"],
    steps: [
      {
        id: "wf1",
        title: L("Alarm vs workflow", "Тревога и процесс"),
        body: L(
          "An alert rule raises an event. A BPMN workflow can create an operator task, wait for acknowledge, escalate, or call a hub function. Use workflows when the reaction has steps.",
          "Правило тревоги поднимает событие. Процесс BPMN может создать задачу оператору, ждать подтверждения, эскалировать или вызвать функцию узла логики. Процесс нужен, когда у реакции есть шаги.",
        ),
        docSlug: "workflows",
        docLabel: L("Workflows", "Процессы"),
      },
      {
        id: "wf2",
        title: L("Where to look after install", "Куда смотреть после установки"),
        body: L(
          "Marketplace packs like Mini TEC and Lab Training ship workflows under root.platform.workflows. Open System → bindings/schedules tabs when you need timers and correlators too.",
          "Пакеты вроде Mini TEC и Lab Training кладут процессы в root.platform.workflows. Таймеры и корреляторы смотрите во вкладках системы после установки пакета.",
        ),
        action: { type: "open-path", path: "root.platform.workflows" },
        actionLabel: L("Open workflows folder", "Открыть папку процессов"),
      },
      {
        id: "wf3",
        title: L("Keep CONTROL out of the chat bot", "Управление — не через чат-бота"),
        body: L(
          "Default operator AI tools are read-only. Start/stop and CONTROL side-effects stay on hub functions with explicit operator actions — not in the corner assistant.",
          "Инструменты ИИ оператора по умолчанию только читают. Старт/стоп и управляющие эффекты — через функции узла логики и явные кнопки, не через помощника в углу.",
        ),
      },
    ],
  },

  // ── Screens ───────────────────────────────────────────────────────────
  {
    id: "m08-screens",
    track: "screens",
    title: L("Screens and operator", "Экраны и оператор"),
    summary: L(
      "Dashboards for building; operator mode for the shift.",
      "Экраны собирают в админке; режим оператора — для смены.",
    ),
    docs: ["dashboards", "widgets", "operator-guide", "operator-apps"],
    steps: [
      {
        id: "s1",
        title: L("Build in admin", "Сборка в админке"),
        body: L(
          "Dashboards live under root.platform.dashboards. Widgets bind to variables. Heavy logic belongs in hub rules, not in giant widget expressions (the pack warns at ~400 characters).",
          "Экраны лежат в root.platform.dashboards. Виджеты читают переменные. Тяжёлую логику держите в правилах узла логики, а не в огромных выражениях виджетов (пакет предупреждает примерно с 400 символов).",
        ),
        action: {
          type: "open-path",
          path: "root.platform.dashboards.virt-cluster-overview",
        },
        actionLabel: L("Open overview", "Открыть обзор"),
        docSlug: "dashboards",
        docLabel: L("Dashboards", "Экраны"),
      },
      {
        id: "s2",
        title: L("Table → detail", "Таблица → деталь"),
        body: L(
          "The sample overview table uses selection key «device». Choosing a row opens the detail screen for that device.",
          "В учебном обзоре таблица с ключом выбора «device». Выбор строки открывает детальный экран этого устройства.",
        ),
        docSlug: "widgets",
        docLabel: L("Widgets", "Виджеты"),
      },
      {
        id: "s3",
        title: L("Operator mode", "Режим оператора"),
        body: L(
          "Operator mode hides the setup tree. Admin and developer still land in the admin console — use the button below or ?mode=operator&app=platform.",
          "Режим оператора прячет дерево настройки. Admin и developer по-прежнему входят в админку — экран смены откройте кнопкой ниже или ?mode=operator&app=platform.",
        ),
        action: { type: "open-operator", appId: "platform" },
        actionLabel: L("Open Platform HMI", "Открыть экран смены"),
        docSlug: "operator-guide",
        docLabel: L("Operator guide", "Руководство оператора"),
      },
    ],
  },
  {
    id: "m15-scada",
    track: "screens",
    title: L("SCADA mimics", "Мнемосхемы"),
    summary: L(
      "P&ID-style mimics, symbols, selection to a detail card.",
      "Мнемосхемы в духе P&ID, символы, выбор узла в карточку.",
    ),
    docs: ["scada", "dashboards"],
    steps: [
      {
        id: "sc1",
        title: L("Mimic vs form dashboard", "Мнемосхема и табличный экран"),
        body: L(
          "A mimic places symbols on a canvas and binds them to variables. Overview tables are better for lists; mimics are better for plant topology. Mini TEC is the full reference.",
          "Мнемосхема кладёт символы на холст и вяжет их к переменным. Таблицы лучше для списков; мнемосхемы — для топологии объекта. Полный эталон — Mini TEC.",
        ),
        docSlug: "scada",
        docLabel: L("SCADA guide", "Мнемосхемы"),
      },
      {
        id: "sc2",
        title: L("Install a plant with mimics", "Поставьте объект с мнемосхемами"),
        body: L(
          "In Solutions install Mini TEC (paid card) or Lab Training (free). Then open the operator app and switch Generation / Gas / Electrical tabs on Mini TEC.",
          "В «Решениях» поставьте Mini TEC (платная карточка) или Lab Training (бесплатно). Потом откройте приложение оператора: у Mini TEC вкладки Generation / Gas / Electrical.",
        ),
        action: { type: "open-system-tab", tab: "solutions" },
        actionLabel: L("Open Solutions", "Открыть «Решения»"),
        docSlug: "reference-mini-tec-walkthrough",
        docLabel: L("Mini TEC walkthrough", "Разбор Mini TEC"),
      },
      {
        id: "sc3",
        title: L("Selection on the canvas", "Выбор на холсте"),
        body: L(
          "Click a unit on the mimic — the detail card should update (power, status, sparkline). That is setSelection, the same idea as selectionKey on tables.",
          "Клик по агрегату на мнемосхеме должен обновить карточку справа (мощность, статус, мини-график). Тот же приём, что ключ выбора у таблиц.",
        ),
      },
    ],
  },
  {
    id: "m09-ai",
    track: "screens",
    title: L("AI Studio and assistant", "ИИ-студия и помощник"),
    summary: L(
      "Long jobs in AI Studio; short questions on the corner button.",
      "Длинные задачи — в ИИ-студии; короткие вопросы — у кнопки в углу.",
    ),
    docs: ["ai-development", "ai-agent"],
    steps: [
      {
        id: "i1",
        title: L("AI Studio", "ИИ-студия"),
        body: L(
          "Top tab «AI Studio»: describe work in plain language — create devices, rules, screens, inspect runs, work with solution packages.",
          "Верхняя вкладка «ИИ-студия»: задачи обычным языком — создать устройство, правило, экран, посмотреть ход работы, возиться с пакетом решения.",
        ),
        action: { type: "open-workspace", tab: "ai-studio" },
        actionLabel: L("Open AI Studio", "Открыть ИИ-студию"),
        docSlug: "ai-development",
        docLabel: L("AI Studio guide", "Про ИИ-студию"),
      },
      {
        id: "i2",
        title: L("Corner assistant", "Помощник в углу"),
        body: L(
          "The round AI button bottom-right follows what you have open (tree node, editor, System tab). Use it for short “what is this?” questions.",
          "Круглая кнопка AI справа внизу смотрит на то, что открыто (узел, редактор, вкладка системы). Для коротких вопросов «что это?».",
        ),
        action: {
          type: "open-path",
          path: "root.platform.devices.virt-cluster.hub",
        },
        actionLabel: L("Select the hub first", "Сначала выбрать узел логики"),
        docSlug: "ai-agent",
        docLabel: L("Agent notes", "Про агента"),
      },
      {
        id: "i3",
        title: L("When to use which", "Когда что открывать"),
        body: L(
          "Multi-step changes and packages → AI Studio. One-off explain/fix on the current screen → corner assistant.",
          "Многошаговые изменения и пакеты → ИИ-студия. Разово объяснить или поправить то, что на экране → помощник в углу.",
        ),
      },
    ],
  },

  // ── Marketplace ───────────────────────────────────────────────────────
  {
    id: "m11-solutions",
    track: "marketplace",
    title: L("Solution catalog", "Каталог решений"),
    summary: L(
      "Marketplace cards and installed apps — not hand-copied trees.",
      "Карточки каталога и установленные приложения — не копируйте дерево руками.",
    ),
    docs: ["marketplace", "applications", "customer-demo-playbook"],
    steps: [
      {
        id: "c1",
        title: L("Solutions tab", "Вкладка «Решения»"),
        body: L(
          "System → Solutions shows the marketplace and installed applications. Install needs admin (or developer). Operator gets 403.",
          "Система → Решения: витрина и установленные приложения. Ставит admin (или developer). роль operator получит отказ.",
        ),
        action: { type: "open-system-tab", tab: "solutions" },
        actionLabel: L("Open Solutions", "Открыть «Решения»"),
        docSlug: "marketplace",
        docLabel: L("Marketplace", "Каталог решений"),
      },
      {
        id: "c2",
        title: L("Preset vs marketplace", "Встроенный пример и каталог"),
        body: L(
          "The virtual cluster is a built-in preset (module 1). Other demos are catalog cards: Building HVAC, MQTT Temperature Lab, Lab Training, MES Reference, Oil Control, Mini TEC…",
          "Виртуальный кластер — встроенный пример (модуль 1). Остальные демо — карточки каталога: Building HVAC, MQTT Temperature Lab, Lab Training, MES Reference, Ойл Контроль, Mini TEC…",
        ),
      },
      {
        id: "c3",
        title: L("After install", "После установки"),
        body: L(
          "Look at «Installed applications», open the operator app, then walk the tree: applications.<appId>, singleton-blueprints, devices, dashboards. The next modules do that for concrete cards.",
          "Смотрите блок установленных, откройте приложение оператора, потом дерево: applications.<appId>, singleton-blueprints, devices, dashboards. Следующие модули разбирают конкретные карточки.",
        ),
      },
    ],
  },
  {
    id: "m16-lab-hvac",
    track: "marketplace",
    title: L("Building HVAC", "Климат здания (HVAC)"),
    summary: L(
      "Free card: comfort zones, setpoints, Haystack tags, hub BFF.",
      "Бесплатная карточка: зоны комфорта, уставки, семантические теги Haystack, функции на узле логики.",
    ),
    docs: ["reference-building-hvac-walkthrough", "marketplace"],
    steps: [
      {
        id: "hv1",
        title: L("Install the card", "Поставьте карточку"),
        body: L(
          "In Solutions find «Building HVAC Reference» (slug building-hvac), pricing free. Install. Then open operator with app=building-hvac.",
          "В «Решениях» найдите «Building HVAC Reference» (slug building-hvac), бесплатно. Установите. Потом оператор: app=building-hvac.",
        ),
        action: { type: "open-system-tab", tab: "solutions" },
        actionLabel: L("Open Solutions", "Открыть «Решения»"),
        docSlug: "reference-building-hvac-walkthrough",
        docLabel: L("HVAC walkthrough", "Разбор HVAC"),
      },
      {
        id: "hv2",
        title: L("Logic hub", "Узел логики"),
        body: L(
          "Hub blueprint: root.platform.singleton-blueprints.building-hvac-app-hub-v1. Function hvac_listZones feeds the zone table — SQL + tree, no custom Java in the server.",
          "Хаб: root.platform.singleton-blueprints.building-hvac-app-hub-v1. Функция hvac_listZones кормит таблицу зон — SQL и дерево, без своего Java в сервере.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.singleton-blueprints.building-hvac-app-hub-v1",
        },
        actionLabel: L("Open HVAC hub", "Открыть узел логики HVAC"),
        hint: L(
          "If the path is missing, the card is not installed yet.",
          "Если пути нет — карточка ещё не установлена.",
        ),
      },
      {
        id: "hv3",
        title: L("Operator screen", "Экран оператора"),
        body: L(
          "Open the Building HVAC operator app. You should see zones (L1-OPEN-01…), temperature, setpoint, cool/heat mode. That is the pattern for domain tables + hub functions.",
          "Откройте операторское приложение Building HVAC. Зоны (L1-OPEN-01…), температура, уставка, режим cool/heat. Это шаблон: доменные таблицы + функции узла логики.",
        ),
        action: { type: "open-operator", appId: "building-hvac" },
        actionLabel: L("Open HVAC operator", "Открыть оператор HVAC"),
      },
    ],
  },
  {
    id: "m17-lab-mqtt",
    track: "marketplace",
    title: L("MQTT Temperature Lab", "Лаборатория MQTT"),
    summary: L(
      "Free card: MQTT sensors, auto-provisioning, alert — and why not to flood the journal.",
      "Бесплатная карточка: датчики MQTT, автосоздание, тревога — и почему не включать поток журнала.",
    ),
    docs: ["messaging", "lab-without-plc", "anti-patterns"],
    steps: [
      {
        id: "mq1",
        title: L("Install MQTT Temperature Lab", "Поставьте MQTT Temperature Lab"),
        body: L(
          "Catalog card «MQTT Temperature Lab» (slug mqtt-temperature, appId mqtt-temperature-lab). Free. Needs a reachable MQTT broker for live values — the tree still teaches the shape without it.",
          "Карточка «MQTT Temperature Lab» (slug mqtt-temperature, appId mqtt-temperature-lab). Бесплатно. Живые значения — если брокер доступен; дерево всё равно показывает форму решения.",
        ),
        action: { type: "open-system-tab", tab: "solutions" },
        actionLabel: L("Open Solutions", "Открыть «Решения»"),
        docSlug: "messaging",
        docLabel: L("Messaging / MQTT", "Сообщения / MQTT"),
      },
      {
        id: "mq2",
        title: L("Last value, not every message", "Последнее значение, не каждое сообщение"),
        body: L(
          "For high-rate MQTT leave eventJournalEnabled off unless you have audit and retention. Prefer last-value variables (пишите в переменную, не в поток событий). This is a hard field lesson.",
          "Для частого MQTT журнал событий MQTT лучше выключить, если нет аудита и политики хранения. Обычно хватает последнего значения в переменной (пишите в переменную, не в поток событий). Это ошибка с площадок.",
        ),
        docSlug: "anti-patterns",
        docLabel: L("Common mistakes", "Частые ошибки"),
      },
      {
        id: "mq3",
        title: L("Lab without a PLC", "Лаба без ПЛК"),
        body: L(
          "Want Modbus/MQTT simulators on a laptop? Read Lab without a PLC, then Lab Training for 18 screen exercises.",
          "Нужны симуляторы Modbus/MQTT на ноутбуке? Читайте «Лаба без ПЛК», потом Lab Training — 18 упражнений по экранам.",
        ),
        docSlug: "lab-without-plc",
        docLabel: L("Lab without a PLC", "Лаба без ПЛК"),
      },
    ],
  },
  {
    id: "m18-lab-mes",
    track: "marketplace",
    title: L("MES Reference", "MES: отгрузка и резервуары"),
    summary: L(
      "Dispatch orders + tanks in SQL, hub BFF, rack telemetry and overheat.",
      "Заявки на отгрузку и резервуары в SQL, функции на узле логики, телеметрия стояка и перегрев.",
    ),
    docs: ["reference-mes-walkthrough", "applications"],
    steps: [
      {
        id: "me1",
        title: L("Install MES Reference", "Поставьте MES Reference"),
        body: L(
          "Card slug mes-reference. Creates schema app_mes_ref, seed orders DO-1001/DO-1002, hub mes-reference-hub-v1, rack device, overheat alert.",
          "Slug карточки: mes-reference. Появятся схема app_mes_ref, заявки DO-1001/DO-1002, узел mes-reference-hub-v1, устройство стояка, тревога перегрева.",
        ),
        action: { type: "open-system-tab", tab: "solutions" },
        actionLabel: L("Open Solutions", "Открыть «Решения»"),
        docSlug: "reference-mes-walkthrough",
        docLabel: L("MES walkthrough", "Разбор MES"),
      },
      {
        id: "me2",
        title: L("Hub functions", "Функции узла"),
        body: L(
          "Open root.platform.singleton-blueprints.mes-reference-hub-v1. Functions mes_listOrders, mes_startFilling, mes_completeFilling — pending → filling → completed.",
          "Откройте root.platform.singleton-blueprints.mes-reference-hub-v1. Функции mes_listOrders, mes_startFilling, mes_completeFilling — статусы pending → filling → completed.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.singleton-blueprints.mes-reference-hub-v1",
        },
        actionLabel: L("Open MES hub", "Открыть узел логики MES"),
      },
      {
        id: "me3",
        title: L("Tree + SQL together", "Дерево и SQL вместе"),
        body: L(
          "Orders live in SQL; rack temperature is a DEVICE variable. The hub joins both worlds. That split is the MES pattern on ISPF — not a second custom backend.",
          "Заявки живут в SQL; температура стояка — переменная DEVICE. Хаб связывает оба мира. Это и есть MES-паттерн на ISPF — не второй самописный бэкенд.",
        ),
      },
    ],
  },
  {
    id: "m22-lab-training",
    track: "marketplace",
    title: L("Lab Training pack", "Учебный пакет Lab Training"),
    summary: L(
      "Free card with 18 exercises: charts, forms, reports, ACL, composite widgets.",
      "Бесплатная карточка на 18 упражнений: графики, формы, отчёты, права доступа, составные виджеты.",
    ),
    docs: ["lab-training", "reports", "widgets"],
    steps: [
      {
        id: "lt1",
        title: L("Install Lab Training", "Поставьте Lab Training"),
        body: L(
          "Free card lab-training. Creates application, data source, operator app, and dashboards lab-* under root.platform.dashboards.",
          "Бесплатная карточка lab-training. Появятся приложение, источник данных, операторское приложение и экраны lab-* в root.platform.dashboards.",
        ),
        action: { type: "open-system-tab", tab: "solutions" },
        actionLabel: L("Open Solutions", "Открыть «Решения»"),
        docSlug: "lab-training",
        docLabel: L("Lab Training guide", "Руководство Lab Training"),
      },
      {
        id: "lt2",
        title: L("Pick one exercise screen", "Откройте один учебный экран"),
        body: L(
          "Try lab-charts (live charts), lab-history (history table), or lab-calculator (spreadsheet widget). The guide lists all 18 with paths.",
          "Попробуйте lab-charts (живые графики), lab-history (таблица истории) или lab-calculator (виджет таблицы). В гиде — все 18 с путями.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.dashboards.lab-charts",
        },
        actionLabel: L("Open lab-charts", "Открыть lab-charts"),
        hint: L("Missing path → install the card first.", "Нет пути → сначала установите карточку."),
      },
      {
        id: "lt3",
        title: L("Reports and ACL", "Отчёты и права доступа"),
        body: L(
          "Report lab-all-devices-table lists lab-* devices. Users lab-user-a / lab-user-b show cross-ACL on two virtual devices — open as those users if the local profile created them.",
          "Отчёт lab-all-devices-table перечисляет устройства lab-*. Пользователи lab-user-a / lab-user-b показывают перекрёстные права на двух учебных устройствах — зайдите ими, если профиль local их создал.",
        ),
        action: { type: "open-path", path: "root.platform.reports" },
        actionLabel: L("Open reports", "Открыть отчёты"),
        docSlug: "reports",
        docLabel: L("Reports", "Отчёты"),
      },
    ],
  },
  {
    id: "m19-external-ui",
    track: "marketplace",
    title: L("Oil Control and ui-pack", "Ойл Контроль и свой интерфейс"),
    summary: L(
      "Domain React SPA at /apps/<appId>/, BFF on the hub — not pages inside web-console.",
      "Своё веб-приложение на /apps/<appId>/, данные через функции узла логики — не страницы внутри web-console.",
    ),
    docs: ["external-ide", "marketplace", "applications"],
    steps: [
      {
        id: "ui1",
        title: L("Why a separate SPA", "Зачем отдельное веб-приложение"),
        body: L(
          "Built-in dashboards cover standard HMI. Maps, dense tables, custom forms → React app in Cursor/VS Code, shipped as ui-pack, hosted at /apps/<appId>/.",
          "Встроенных экранов хватает для обычной смены. Карты, плотные таблицы, свои формы — отдельное веб-приложение в Cursor или VS Code, поставка пакетом интерфейса (ui-pack) на /apps/<appId>/.",
        ),
        docSlug: "external-ide",
        docLabel: L("External IDE guide", "Свой интерфейс во внешнем редакторе"),
      },
      {
        id: "ui2",
        title: L("Install Oil Control", "Поставьте Ойл Контроль"),
        body: L(
          "Card oil-control (free) plus companion oil-control-ui. After install open /apps/oil-control/ — fuel balance, tanks, quality. Data goes through BFF invoke, not by inventing admin pages.",
          "Карточка oil-control (бесплатно) и компаньон oil-control-ui. После установки откройте /apps/oil-control/ — баланс топлива, резервуары, качество. Данные через вызов функций узла, без самодельных страниц в админке.",
        ),
        action: { type: "open-system-tab", tab: "solutions" },
        actionLabel: L("Open Solutions", "Открыть «Решения»"),
      },
      {
        id: "ui3",
        title: L("Rules for product UI", "Правила для своего интерфейса"),
        body: L(
          "Do not add industry pages to apps/web-console. Do not add domain Java to ispf-server for screen CRUD. Hub functions + ui-pack. Vite base must be /apps/<appId>/.",
          "Не добавляйте отраслевые страницы в apps/web-console. Не пишите свой Java в сервер платформы ради экранов. Функции узла + пакет интерфейса. Базовый путь сборки — /apps/<appId>/.",
        ),
      },
    ],
  },
  {
    id: "m23-mini-tec",
    track: "marketplace",
    title: L("Mini TEC plant", "Мини-ТЭЦ"),
    summary: L(
      "Paid reference: GPUs, gas, switchgear, diesel, load — full SCADA twin.",
      "Платный эталон: ГПУ, газ, РУ, ДГУ, нагрузка — полный SCADA-двойник.",
    ),
    docs: ["reference-mini-tec-walkthrough", "scada"],
    steps: [
      {
        id: "mt1",
        title: L("What you get", "Что внутри"),
        body: L(
          "Plant folder root.platform.devices.mini-tec-plant with gpu-01…03, grpb, rumb-10kv, dgu, load-module, and station-hub (SINGLETON). Telemetry from virtual profiles tec-*.",
          "Папка root.platform.devices.mini-tec-plant: gpu-01…03, grpb, rumb-10kv, dgu, load-module и station-hub (SINGLETON). Телеметрия с virtual-профилей tec-*.",
        ),
        docSlug: "reference-mini-tec-walkthrough",
        docLabel: L("Mini TEC walkthrough", "Разбор Mini TEC"),
      },
      {
        id: "mt2",
        title: L("Install or skip", "Поставить или пропустить"),
        body: L(
          "Paid card mini-tec needs an activation key from the vendor. If you have it — install from Solutions. If not — still read the walkthrough: the tree layout is the teaching point.",
          "Платная карточка mini-tec нужна с ключом активации у вендора. Есть ключ — ставьте из «Решений». Нет — всё равно читайте разбор: важна раскладка дерева.",
        ),
        action: { type: "open-system-tab", tab: "solutions" },
        actionLabel: L("Open Solutions", "Открыть «Решения»"),
      },
      {
        id: "mt3",
        title: L("Hub and operator", "Узел логики и оператор"),
        body: L(
          "After install open station-hub and operator app mini-tec. Try zone tabs and a unit click. Training fire on grpb (simulate_fire) trips GPUs via BPMN — read the walkthrough before pressing.",
          "После установки откройте station-hub и оператор mini-tec. Вкладки зон и клик по агрегату. Учебный пожар на grpb (simulate_fire) глушит ГПУ через BPMN — сначала прочитайте разбор.",
        ),
        action: {
          type: "open-path",
          path: "root.platform.devices.mini-tec-plant.station-hub",
        },
        actionLabel: L("Open station hub", "Открыть станционный узел"),
        hint: L("Path appears only after a successful install.", "Путь появится только после успешной установки."),
      },
    ],
  },

  // ── Ops ───────────────────────────────────────────────────────────────
  {
    id: "m10-settings",
    track: "ops",
    title: L("Settings and health", "Настройки и здоровье"),
    summary: L(
      "Runtime settings, metrics, restart when a row asks for it.",
      "Настройки среды, метрики, перезапуск если строка просит.",
    ),
    docs: ["deployment", "observability", "troubleshooting"],
    steps: [
      {
        id: "x1",
        title: L("Runtime settings", "Настройки среды"),
        body: L(
          "System → settings: Redis, NATS, AI provider, MCP, tenant isolation. Some apply live; others need a server restart — the row says so.",
          "Система → настройки: Redis, NATS, провайдер ИИ, MCP, изоляция тенантов. Часть действует сразу, часть — после перезапуска сервера: строка об этом пишет.",
        ),
        action: { type: "open-system-settings" },
        actionLabel: L("Open settings", "Открыть настройки"),
        docSlug: "deployment",
        docLabel: L("Deployment", "Развёртывание"),
      },
      {
        id: "x2",
        title: L("Metrics", "Метрики"),
        body: L(
          "System → Metrics shows platform health. From outside you can call /actuator/health and /api/v1/info without a token.",
          "Система → Метрики — здоровье платформы. Снаружи без токена доступны /actuator/health и /api/v1/info.",
        ),
        action: { type: "open-system-tab", tab: "metrics" },
        actionLabel: L("Open metrics", "Открыть метрики"),
        docSlug: "observability",
        docLabel: L("Observability", "Контроль состояния"),
      },
      {
        id: "x3",
        title: L("When something breaks", "Когда что-то ломается"),
        body: L(
          "Console blank, driver stuck, marketplace install 403 — start with the troubleshooting guide before rewriting the project.",
          "Пустая консоль, зависший драйвер, отказ при установке из каталога — сначала откройте раздел про неисправности, потом не переписывайте проект.",
        ),
        docSlug: "troubleshooting",
        docLabel: L("Troubleshooting", "Устранение неисправностей"),
      },
    ],
  },
  {
    id: "m20-security",
    track: "ops",
    title: L("Roles and security", "Роли и безопасность"),
    summary: L(
      "admin vs operator, object ACL, what the shift must not edit.",
      "роли admin и operator, права на объектах, что смена не должна править.",
    ),
    docs: ["security", "operator-guide", "multi-tenant"],
    steps: [
      {
        id: "sec1",
        title: L("Roles in practice", "Роли на практике"),
        body: L(
          "admin configures the tree. operator works the shift screens and must not rewrite layouts or install marketplace packs. developer sits between for solution work.",
          "admin настраивает дерево. operator работает на экранах смены и не должен переписывать раскладки и ставить пакеты из каталога. developer — между ними для работы над решением.",
        ),
        docSlug: "security",
        docLabel: L("Security", "Безопасность"),
      },
      {
        id: "sec2",
        title: L("Check as operator", "Проверьте под ролью operator"),
        body: L(
          "Open the operator app. Confirm there is no Explorer tree and no Solutions install. That is the intended split.",
          "Откройте приложение оператора. Убедитесь, что нет дерева настройки и установки из «Решений». Так и задумано.",
        ),
        action: { type: "open-operator", appId: "platform" },
        actionLabel: L("Open Platform HMI", "Открыть экран смены"),
      },
      {
        id: "sec3",
        title: L("Tenants and demos", "Несколько заказчиков и демо-пароли"),
        body: L(
          "Default admin/admin is for lab only — change before any network exposure. Multi-tenant isolation is a separate guide when you host several customers on one cluster.",
          "Пара admin/admin — только для лаборатории: смените до выхода в сеть. Несколько заказчиков на одном сервере — отдельная тема про изоляцию.",
        ),
        docSlug: "multi-tenant",
        docLabel: L("Multi-tenant", "Несколько заказчиков на одном сервере"),
      },
    ],
  },
  {
    id: "m24-cluster-federation",
    track: "ops",
    title: L("Cluster and federation", "Кластер и федерация"),
    summary: L(
      "Several ISPF nodes together, or several sites under one hub.",
      "Несколько узлов ISPF вместе или несколько площадок под одним центром.",
    ),
    docs: ["cluster", "federation"],
    steps: [
      {
        id: "cf1",
        title: L("Cluster vs one node", "Кластер и один узел"),
        body: L(
          "A local lab runs one process. A plant cluster shares the tree across replicas (Redis, NATS). Open System → Cluster when the profile enables it.",
          "В лаборатории обычно один процесс. На площадке кластер делит дерево между репликами (Redis, NATS). Откройте Система → Кластер, если профиль это включает.",
        ),
        action: { type: "open-system-tab", tab: "cluster" },
        actionLabel: L("Open Cluster", "Открыть «Кластер»"),
        docSlug: "cluster",
        docLabel: L("Cluster", "Кластер"),
      },
      {
        id: "cf2",
        title: L("Federation", "Федерация"),
        body: L(
          "Federation connects remote ISPF sites without merging them into one database. Peers appear under root.platform.federation.* or as bound local paths.",
          "Федерация связывает удалённые установки ISPF без общей базы. Узлы площадок видны под root.platform.federation.* или как привязанные локальные пути.",
        ),
        docSlug: "federation",
        docLabel: L("Federation", "Федерация"),
      },
      {
        id: "cf3",
        title: L("Do not confuse the two", "Не путайте одно с другим"),
        body: L(
          "Cluster = high availability of one deployment. Federation = several deployments talking to each other. Pick the guide that matches your topology.",
          "Кластер — отказоустойчивость одной установки. Федерация — несколько установок, которые разговаривают друг с другом. Берите ту статью, что совпадает с вашей схемой.",
        ),
      },
    ],
  },
  {
    id: "m25-collab-backup",
    track: "ops",
    title: L("Change sets and backup", "Наборы изменений и резерв"),
    summary: L(
      "Safe group edits on a live tree, plus export/import of platform state.",
      "Безопасные групповые правки на живом дереве и выгрузка/загрузка состояния.",
    ),
    docs: ["collaboration"],
    steps: [
      {
        id: "cb1",
        title: L("Change sets", "Наборы изменений"),
        body: L(
          "System → Change sets batches several tree edits with a preview before apply. Use this for controlled promotions on a live server — not for shipping a whole application (that is bundle.json).",
          "Система → наборы изменений собирает несколько правок дерева с предварительным просмотром. Так аккуратно выкатывают правки на живом сервере. Целое приложение возят пакетом bundle.json.",
        ),
        action: { type: "open-system-tab", tab: "changeSets" },
        actionLabel: L("Open change sets", "Открыть наборы изменений"),
        docSlug: "collaboration",
        docLabel: L("Collaboration", "Совместная работа"),
      },
      {
        id: "cb2",
        title: L("Backup", "Резервная копия"),
        body: L(
          "System → Backup exports and imports platform JSON. Use it for lab snapshots and recovery drills — not as a substitute for database backups in production.",
          "Система → резервная копия выгружает и загружает JSON платформы. Удобно для снимков лаборатории и учений. В бою это не замена резервным копиям базы.",
        ),
        action: { type: "open-system-tab", tab: "backup" },
        actionLabel: L("Open backup", "Открыть резервную копию"),
      },
      {
        id: "cb3",
        title: L("Revisions and leases", "Ревизии и блокировки"),
        body: L(
          "The tree keeps revisions so two engineers do not silently overwrite each other. Subtree leases and presence show who is editing — read the collaboration guide before sharing a production tree.",
          "У узлов есть ревизии: два инженера не перетирают правки молча. Блокировки поддерева и присутствие показывают, кто правит. Перед общей работой на боевом дереве прочитайте раздел про совместную работу.",
        ),
      },
    ],
  },
  {
    id: "m26-formulas-schedules",
    track: "ops",
    title: L("Formulas and schedules", "Формулы и расписания"),
    summary: L(
      "Reusable analytics formulas and timed invokes from System.",
      "Общие аналитические формулы и вызовы по расписанию из «Системы».",
    ),
    docs: ["expression-language", "automation"],
    steps: [
      {
        id: "fs1",
        title: L("Analytics formulas", "Аналитические формулы"),
        body: L(
          "System → Formulas holds site-wide reusable expressions for historian math. Prefer them over copy-pasting the same CEL into dozens of bindings.",
          "Система → формулы — общие выражения для расчётов по истории. Лучше одна формула на площадке, чем копипаста одного и того же выражения в десятки правил.",
        ),
        action: { type: "open-system-tab", tab: "formulas" },
        actionLabel: L("Open formulas", "Открыть формулы"),
      },
      {
        id: "fs2",
        title: L("Schedules", "Расписания"),
        body: L(
          "System → Schedules runs hub functions on an interval (daily journal, rollups, housekeeping). Pair with workflows when the reaction needs human steps.",
          "Система → расписания запускает функции узла по интервалу (суточный журнал, агрегаты, уборка). Если нужны шаги человека — рядом процессы BPMN.",
        ),
        action: { type: "open-system-tab", tab: "schedules" },
        actionLabel: L("Open schedules", "Открыть расписания"),
      },
      {
        id: "fs3",
        title: L("Semantic export", "Семантический экспорт"),
        body: L(
          "System → Semantic export pushes Haystack/Brick tags for integration. Building HVAC already seeds Haystack markers — useful when a partner system needs a tagged model.",
          "Система → семантический экспорт отдаёт теги Haystack/Brick для стыковки. В Building HVAC маркеры уже заложены — нужно, когда внешней системе нужна размеченная модель.",
        ),
        action: { type: "open-system-tab", tab: "semanticExport" },
        actionLabel: L("Open semantic export", "Открыть семантический экспорт"),
      },
    ],
  },

  // ── Ship ──────────────────────────────────────────────────────────────
  {
    id: "m21-ship",
    track: "ship",
    title: L("Package and ship", "Упаковка и поставка"),
    summary: L(
      "bundle.json, validate, ui-pack — not hand-copied nodes between servers.",
      "пакет bundle.json и проверка ispf validate — не копирование узлов руками между серверами.",
    ),
    docs: ["solution-developer-guide", "external-ide", "air-gap-deployment", "plugins"],
    steps: [
      {
        id: "sh1",
        title: L("Ship as a package", "Поставка пакетом"),
        body: L(
          "Real projects travel with ispf pack / validate and a signed bundle. Hand-copying nodes between servers loses migrations, functions, and operator UI wiring.",
          "Боевые проекты возят через ispf pack / validate и подписанный пакет. Копирование узлов руками теряет миграции, функции и привязку экрана оператора.",
        ),
        docSlug: "solution-developer-guide",
        docLabel: L("Solution developer guide", "Руководство разработчика решений"),
      },
      {
        id: "sh2",
        title: L("Air-gap", "Закрытый контур"),
        body: L(
          "No marketplace reach? Import the same bundle offline. Air-gap deployment guide covers the path without inventing a second product.",
          "Нет доступа к витрине? Тот же пакет импортируют офлайн. Руководство по закрытому контуру описывает путь без второго «продукта».",
        ),
        docSlug: "air-gap-deployment",
        docLabel: L("Air-gap deployment", "Закрытый контур"),
      },
      {
        id: "sh3",
        title: L("Custom UI packs", "Свой интерфейс (ui-pack)"),
        body: L(
          "When dashboards are not enough, build the SPA in an external IDE, zip as ui-pack, bind via marketplace or local install. Oil Control is the dogfood example.",
          "Когда встроенных экранов мало — веб-приложение во внешнем редакторе, zip как ui-pack, установка из каталога или локально. Ойл Контроль — живой пример.",
        ),
        docSlug: "external-ide",
        docLabel: L("External IDE", "Свой интерфейс во внешнем редакторе"),
      },
      {
        id: "sh4",
        title: L("Plugins", "Плагины"),
        body: L(
          "Extra drivers and platform extensions arrive as plugins — separate from solution bundles. Read the plugins guide before mixing commercial packs into a plant image.",
          "Дополнительные драйверы и расширения платформы приходят плагинами — это не то же самое, что пакет решения. Перед смешиванием коммерческих пакетов в образ площадки прочитайте раздел про плагины.",
        ),
        docSlug: "plugins",
        docLabel: L("Plugins", "Плагины"),
      },
    ],
  },
  {
    id: "m12-hygiene",
    track: "ship",
    title: L("Common mistakes", "Частые ошибки"),
    summary: L(
      "Field footguns the platform already warns about.",
      "Грабли с площадок, о которых платформа уже предупреждает.",
    ),
    docs: ["anti-patterns", "known-limitations"],
    steps: [
      {
        id: "p1",
        title: L("Logic on DEVICE", "Логика на DEVICE"),
        body: L(
          "Putting station logic on a device node feels handy and ages badly. Use a SINGLETON or INSTANCE hub.",
          "Логику станции на узле устройства класть удобно — и потом больно. Нужен узел логики SINGLETON или INSTANCE.",
        ),
        docSlug: "anti-patterns",
        docLabel: L("Common mistakes", "Частые ошибки"),
      },
      {
        id: "p2",
        title: L("Heavy widget formulas", "Тяжёлые формулы в виджетах"),
        body: L(
          "Giant expressions in widgets are hard to test. Prefer hub rules; widgets should mostly bind variables.",
          "Гигантские выражения в виджетах трудно проверять. Лучше правила на узле логики; виджеты в основном показывают переменные.",
        ),
      },
      {
        id: "p3",
        title: L("MQTT event flood", "Поток MQTT-событий"),
        body: L(
          "Leave event journaling off for high-rate MQTT unless you have audit needs and retention. Prefer last-value variables.",
          "Для частого MQTT журнал событий лучше выключить, если нет аудита и политики хранения. Обычно хватает последнего значения в переменной.",
        ),
      },
      {
        id: "p4",
        title: L("Know the limits", "Знайте границы"),
        body: L(
          "Not every scorecard claim is shipped. Read known limitations before promising a customer HA ClickHouse clustering managed by ISPF — that stays the operator’s ClickHouse.",
          "Не всё из «витрины обещаний» уже в продукте. Перед обещанием заказчику прочитайте known limitations: кластер ClickHouse силами ISPF — это всё ещё ClickHouse у оператора.",
        ),
        docSlug: "known-limitations",
        docLabel: L("Known limitations", "Известные ограничения"),
      },
      {
        id: "p5",
        title: L("Come back anytime", "Возвращайтесь"),
        body: L(
          "Reopen this textbook from the Guide button. Re-run modules after you install a marketplace card — the paths become real.",
          "Учебник снова откроется кнопкой «Учебник». Модули можно пройти снова после установки карточки — пути станут живыми.",
        ),
      },
    ],
  },
];

export function getCourseModule(moduleId: string): CourseModule | undefined {
  return COURSE_MODULES.find((module) => module.id === moduleId);
}

export function getDefaultModuleId(): string {
  return COURSE_MODULES[0]?.id ?? "m01-welcome";
}
