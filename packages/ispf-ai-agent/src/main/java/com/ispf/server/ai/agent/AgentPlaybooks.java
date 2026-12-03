package com.ispf.server.ai.agent;

import com.ispf.server.bootstrap.LabBlueprintBootstrap;
import com.ispf.server.bootstrap.PlatformReferenceBlueprintBootstrap;
import com.ispf.server.automation.AutomationTreeService;
import com.ispf.server.dashboard.DashboardLayouts;

/**
 * Curated multi-step recipes for the tree-first agent (referenced from system prompt).
 * <p>
 * Never use {@link String#formatted(String, Object...)} here — playbooks contain {@code %}, JSON, and paths
 * that break format strings. Use string concatenation only.
 */
public final class AgentPlaybooks {

    /** Documented INSTANCE model — docs/en/blueprints.md § snmp-agent-v1. */
    public static final String SNMP_MODEL = PlatformReferenceBlueprintBootstrap.SNMP_AGENT_MODEL;
    public static final String SNMP_DRIVER_ID = "snmp";

    public static final String VIRT_CLUSTER_FOLDER = "root.platform.devices.virt-cluster";
    /** Application logic hub — SINGLETON catalog, not under devices. */
    public static final String VIRT_CLUSTER_HUB = "root.platform.singleton-blueprints.virt-cluster-hub";
    public static final String VIRT_CLUSTER_DEV_01 = VIRT_CLUSTER_FOLDER + ".dev-01";
    public static final String VIRT_CLUSTER_DEV_02 = VIRT_CLUSTER_FOLDER + ".dev-02";
    public static final String VIRT_CLUSTER_DEV_03 = VIRT_CLUSTER_FOLDER + ".dev-03";
    public static final String VIRT_CLUSTER_OVERVIEW = "root.platform.dashboards.virt-cluster-overview";
    public static final String VIRT_CLUSTER_DETAIL = "root.platform.dashboards.virt-cluster-detail";
    public static final String VIRT_CLUSTER_ALERT = "root.platform.alert-rules.virt-cluster-error";
    public static final String VIRT_CLUSTER_LAB_CONFIG =
            "{\"profile\":\"lab\",\"sineAmplitude\":\"10\",\"sawtoothAmplitude\":\"5\","
                    + "\"triangleAmplitude\":\"5\",\"periodSec\":\"30\"}";

    private AgentPlaybooks() {
    }

    public static String snmpLocalhostMonitoring() {
        return """
                ## SNMP localhost — мониторинг ресурсов хоста
                
                Цель: устройство SNMP на 127.0.0.1:161, метрики CPU/RAM/сеть, дашборд.
                
                Шаги:
                1. search_context query="snmp agent device monitoring dashboard" topic=drivers — templateId (INSTANCE),
                   driverConfigJson, driverPointMappingsJson, dashboard template из документации
                2. list_objects parentPath=root.platform.devices — обязательно до create_object
                3. get_object path=<devicePath из запроса или docs> — если OK, переиспользовать; иначе create_object:
                   parentPath=root.platform.devices, name=<из запроса>, type=DEVICE,
                   displayName=<из запроса>, templateId=<из search_context, INSTANCE>,
                   driverId=snmp, autoStartDriver=false
                4. set_variable path=<devicePath> name=driverConfigJson value=<из search_context>
                5. set_variable path=<devicePath> name=driverPointMappingsJson value=<из search_context>
                6. configure_driver devicePath=<devicePath> driverId=snmp autoStart=true
                7. list_variables path=<devicePath> — показать метрики
                8. get_object path=<dashboardPath из docs> — дашборд; если нет — create_object
                   parentPath=root.platform.dashboards, name=snmp-host-monitoring, type=DASHBOARD, templateId=dashboard-v1
                9. set_dashboard_layout path=<dashboardPath> template=snmp-host-monitoring
                10. finish: summary + result.devicePath + result.dashboardPath
                """;
    }

    public static String snmpDashboardLayoutHint() {
        return "Use dashboard layout compatible with selectionKey=device and variables: "
                + "sysName, sysUpTime, hrMemorySize, hrProcessorLoad, hrSystemProcesses, "
                + "hrSystemNumUsers, ifNumber, ifInOctets, ifOutOctets, status.online. "
                + "Reference length: " + DashboardLayouts.SNMP_HOST_MONITORING_DASHBOARD.length() + " chars.";
    }

    public static String dashboardLayoutEditing() {
        return AgentDashboardGuide.referenceText()
                + "\n\n### Быстрое редактирование layout\n\n"
                + "1. get_dashboard_layout path=<dashboardPath> — прочитать текущий layout\n"
                + "2a. set_dashboard_layout path=<dashboardPath> template=<из search_context или get_dashboard_layout> — восстановить эталон\n"
                + "2b. add_dashboard_widget path=<dashboardPath> widget={...} — добавить/заменить один виджет по id\n"
                + "3. finish\n\n"
                + snmpDashboardLayoutHint()
                + "\nНе вызывай search_context больше 1–2 раз подряд — используй get_dashboard_layout.\n";
    }

    public static String dashboardGuide() {
        return AgentDashboardGuide.referenceText();
    }

    public static String snmpIfMibExtension() {
        return """
                ## IF-MIB — дополнительные метрики интерфейса (follow-up)
                
                Работай с path устройства и дашборда из list_objects / get_object в этом ходе.
                
                Шаги:
                1. search_context query="snmp IF-MIB driverPointMappingsJson" topic=drivers
                2. set_variable path=<devicePath> name=driverPointMappingsJson value=<из search_context>
                3. configure_driver devicePath=<devicePath> driverId=snmp autoStart=true
                4. driver_control devicePath=<devicePath> action=poll
                5. add_dashboard_widget path=<dashboardPath> для ifDescr, ifSpeed, ifOperStatus, ifInErrors, ifOutErrors
                6. list_variables path=<devicePath>
                7. finish
                """;
    }

    public static String virtualMeterLab() {
        return """
                ## Virtual driver — meter / filling (lab-training / MES)
                
                Цель: симулятор налива без железа.
                
                Предпочтительно: create_virtual_device (OOTB virtual уже пишет meterLiters/flowRate/filling).
                
                Или вручную:
                1. create_object parentPath=root.platform.devices name=virtual-meter type=DEVICE
                   displayName=Virtual meter, templateId="""
                + LabBlueprintBootstrap.VIRTUAL_UNIFIED_MODEL
                + """
                , driverId=virtual, autoStartDriver=false
                2. set_variable path=... name=driverConfigJson value="""
                + LabBlueprintBootstrap.UNIFIED_DRIVER_CONFIG
                + """
                
                3. set_variable path=... name=driverPointMappingsJson value="""
                + LabBlueprintBootstrap.UNIFIED_POINT_MAPPINGS
                + """
                
                4. configure_driver devicePath=... driverId=virtual autoStart=true
                   (после set_variable configure_driver подхватывает driverConfigJson с устройства)
                5. list_variables — meterLiters, flowRate, filling (count>0 обязательно перед finish)
                6. finish только после list_variables
                """;
    }

    public static String virtualPumpStation() {
        return """
                ## Domain adapter: industrial_oil_gas (pump station / NPS reference)
                
                Use ONLY after SIF intake: specBrief + gapMatrix + approved selectedPhase=full + domainAdapter=industrial_oil_gas.
                
                Entity lexicon (names from specBrief.entities — never invent slugs):
                | Kind in TZ | template / approach | Signals (from list_variables) |
                |------------|--------------------|-------------------------------|
                | gate valve (ЗД) | create_virtual_device (OOTB) | temperature, pressure, flowRate |
                | pump (НМ, НПВ) | create_virtual_device (OOTB) | sineWave (vibration proxy), sawtoothWave |
                | flow meter (СИКН) | create_virtual_device (OOTB) | meterLiters, flowRate |
                | tank / reservoir | mixin blueprint tank-farm-tank-v1 | fillLevelMm, rateMmPerHour, valveOpen |
                
                Execution checklist (domainAdapter=industrial_oil_gas):
                0. get_automation_schema topic=objectTypes + search_platform_recipes query="pump station" + list_objects parent=root.platform.devices
                0b. objectTypesCoverage: DEVICE, CUSTOM, ALERT, MIMIC, DASHBOARD, REPORT/CORRELATOR/WORKFLOW if TZ requires
                1. create_object CUSTOM folder — name from specBrief (not hardcoded pump-station)
                2. For each entity in specBrief (full TZ): create_virtual_device (or apply_mixin_blueprint for tanks) → list_variables (mandatory)
                3. configure_variable_history on chart vars (from list_variables only)
                4. create_object MIMIC → save_mimic_diagram bindings from list_variables → get_mimic_diagram verify elementCount>0
                5. create_object DASHBOARD → set_dashboard_layout template=scada-facility-overview (replace mimicPath in template)
                6. configure_alert on hub/device if monitoring scope includes alerts
                7. configure_operator_ui defaultDashboard=<dashboardPath>
                8. finish only after zero ERROR steps in turn
                
                NEVER: invent driver profiles; bind chart without configure_variable_history.
                """
                + industrialAbbreviationsGuide();
    }

    public static String industrialAbbreviationsGuide() {
        return """
                
                ### Oil & gas abbreviations (adapter industrial_oil_gas only)
                ЗД — gate valve (OOTB virtual). НМ/НПВ — pump motor (OOTB sineWave). СИКН — metering (OOTB meterLiters).
                РВС/резервуар — mixin blueprint tank-farm-tank-v1. LSTM/ML forecast — out_of_scope in gapMatrix (user gate), not in platform execution.
                """;
    }

    public static String specIntakeGuide() {
        return """
                ## SIF — Specification Intake Framework (universal intake)
                
                For ANY complex assignment (TZ, long prompt, file): zero mutations until user approves a full-TZ plan.
                Default delivery = complete TZ via 8-layer project blueprint — do NOT auto-shrink to MVP.
                Simple prompts (SNMP localhost, list/show) — fast path, skip 5-turn intake.
                
                Pipeline (complex — analytical):
                1. Classify → assignmentType; decompose implicit phrases → specBrief (entities, FR-* with sourcePhrase)
                2. Discover → search_platform_recipes, list_virtual_profiles, list_objects, get_automation_schema
                3. Scope → intent_scope section maps FR to layers; assumptions[] for inferred items
                4. Gap matrix → each FR → capability (full / out_of_scope) with gapId
                5. Questions → ≤3/turn with options[]; user may batch answers in one message
                6. Plan → plan.sections[] поэтапно (≤2/turn) → SYNTHESIS enriches → approval when gate passes
                
                Finish (planning turn) JSON shape:
                {"type":"finish","result":{
                  "phase":"plan","interactive":true,
                  "assignmentType":"industrial_facility",
                  "specBrief":{"title":"...","entities":[...],"functionalRequirements":[...]},
                  "gapMatrix":[{"requirementId":"FR-1","capabilityId":"CAP_SCADA_MIMIC","status":"full","gapId":"GAP-...","blocksDev":false}],
                  "pitfalls":[{"code":"P_PATH_GROUND_TRUTH","text":"..."}],
                  "handoffFrame":{"handoffId":"...","deliveryPhases":[{"phaseId":"full","steps":["..."]}],"blockingGaps":[]},
                  "plan":{"goal":"Полная реализация по ТЗ","domainAdapter":"industrial_oil_gas","selectedPhase":"full",
                          "objectTypesCoverage":[{"type":"DEVICE","action":"create_virtual_device","reason":"FR-telemetry"},…],
                          "deliveryPhases":[{"phaseId":"full","steps":["list_objects","devices","aggregation","alerts","mimic","dashboard","operator","validation"]}],
                          "conformance":{"smokeCases":[{"id":"S1","case":"...","expected":"OK"}]}},
                  "questions":[
                    {"id":"Q_PROFILE","text":"Профиль виртуальных устройств?","options":[{"label":"Lab sim","value":"virtual-lab"}]},
                    {"id":"Q_NAMING","text":"Префикс имён объектов?","options":[{"label":"nps-","value":"nps-"}]},
                    {"id":"Q_HISTORIAN","text":"Historian для графиков?","options":[{"label":"Включить","value":"history-on"}]}
                  ],
                  "suggestions":[{"label":"Утвердить полный план","message":"Утверждаю план, начинай выполнение","primary":true}]
                }}
                
                Domain adapters (execution plugins): industrial_oil_gas, snmp_lab, mes_terminal, scada_hmi, _default.
                ISPF agent patterns: handoffFrame, GAP registry (blocksDev), conformance smoke.
                
                Approval phrases: «Да, начинаем», «Утверждаю», «OK, start», primary suggestion click.
                """
                + AgentPlanSections.guide()
                + objectTypeCoverageGuide()
                + AgentPreflightService.hookChecklist();
    }

    /**
     * Full object-type sweep + autonomous creation + question categories for complex TZ intake.
     */
    public static String objectTypeCoverageGuide() {
        return """
                
                ## Object-type coverage (mandatory for complex TZ)
                
                Before approval: walk EVERY platform ObjectType relevant to the TZ. Do not skip layers silently.
                Discovery: get_automation_schema topic=objectTypes + list_objects on each catalog root + \
                list_instance_types + list_mixin_blueprints + list_singleton_blueprints + list_virtual_profiles.
                
                | ObjectType | Catalog / parent | Create autonomously when TZ needs it |
                |------------|------------------|--------------------------------------|
                | DEVICE | root.platform.devices | Simulator: create_virtual_device. Field I/O: create_object type=DEVICE, then configure_driver. apply_mixin_blueprint only enriches that object |
                | SINGLETON hub | root.platform.singleton-blueprints (or under devices tree) | ensure_singleton_instance — unique orchestrator; type ≠ DEVICE |
                | INSTANCE twin | instance-types → instantiate | instantiate_instance_type — per-twin logic; may parent DEVICE children |
                | CUSTOM | root.platform.devices.* (folder) or queries | create_object type=CUSTOM — folder / object-query; not a substitute for typed logic hub |
                | DASHBOARD | root.platform.dashboards | create_object type=DASHBOARD, then set_dashboard_layout |
                | MIMIC | root.platform.mimics | create_object type=MIMIC, then save_mimic_diagram |
                | ALERT | root.platform.alert-rules | configure_alert |
                | CORRELATOR | root.platform.correlators | configure_correlator |
                | WORKFLOW | root.platform.workflows | create_object type=WORKFLOW, then save_workflow_bpmn |
                | REPORT | root.platform.reports | configure_report, then run_report preview |
                | SCHEDULE | under application or platform | create_object type=SCHEDULE when TZ mentions cron/jobs |
                | DATA_SOURCE | root.platform.data-sources | create_object type=DATA_SOURCE when SQL/report needs JDBC |
                | APPLICATION | register_application / import_package | bundle deploy when TZ is app-level |
                | FUNCTION | SINGLETON hub or INSTANCE twin — never DEVICE | deploy_tree_function hostKind=SINGLETON|INSTANCE. deploy_app_function is the bundle path, not a second tree create |
                | MODEL strategy | relative / instance / absolute catalogs | pick catalog entry OR instantiate_instance_type OR \
                apply_mixin_blueprint OR ensure_singleton_instance — do NOT ask user to create types manually in UI |
                
                Plan must include objectTypesCoverage[]: [{type, action, reason, modelName?}] for each type used or N/A with reason.
                Execution: create missing types yourself via tools — never defer «создайте вручную в UI» if a tool exists.
                If catalog has no fit: ensure/create SINGLETON hub under singleton-blueprints + create_variable + create_binding_rule, \
                or stack Mixin Blueprints; only then ask user (with options) which catalog model is closest.
                
                ## Questions — maximize dialogue (complex TZ only)
                
                Ask structured questions with options[] — up to 3 per planning turn; user may answer several before sending.
                Each question: id, text, options[] (2–4 clickable choices). Set interactive=true.
                Prefer a planning turn that is ONLY questions (no approval suggestion) until coverage is complete.
                
                Question categories (use all that apply — do not guess silently):
                - Q_ENTITIES: equipment list, naming prefix, folder structure
                - Q_DATA_SOURCE: virtual lab vs SNMP/Modbus vs MQTT vs real PLC
                - Q_PROFILE: virtual device profile per entity kind (lab/meter/unified/tank-farm-tank)
                - Q_MODEL: INSTANCE vs MIXIN vs SINGLETON for new object types
                - Q_HISTORIAN: which variables need configure_variable_history for charts
                - Q_ALERTS: thresholds, watch variables, event names, severity
                - Q_CORRELATOR: patterns, chains, workflow triggers
                - Q_MIMIC: layout style, symbol set, bindings priority
                - Q_DASHBOARD: template choice, drill-down, selectionKey
                - Q_OPERATOR: default dashboard, role screens, configure_operator_ui
                - Q_REPORT: report type, schedule, export format
                - Q_WORKFLOW: BPMN scope, manual vs automatic steps
                - Q_SCHEDULE: cron, timezone (see ADR 0020)
                - Q_APP: bundle import vs greenfield register_application
                - Q_LANGUAGE: RU/EN labels in mimic and dashboards
                
                Fast path (SNMP localhost, list/show): skip sweep — execute immediately.
                """;
    }

    public static String mixinBlueprintsGuide() {
        return """
                ## Mixin Blueprints — mixins для variables / events / functions
                
                Каталог: root.platform.mixin-blueprints. Тип BlueprintType.MIXIN.
                
                | Инструмент | Назначение |
                |------------|------------|
                | list_mixin_blueprints | MIXIN-модели (virtual-lab-v1, …) |
                | list_instance_types | INSTANCE шаблоны (snmp-agent-v1, … — см. docs/en/blueprints.md) |
                | get_object_blueprint | Схема: variables[], events[], functions[] |
                | apply_mixin_blueprint | Прикрепить mixin к существующему objectPath |
                
                Workflow:
                1. create_object DEVICE (можно без templateId — только driver schema от provisionDriver)
                2. apply_mixin_blueprint modelName=virtual-lab-v1 objectPath=...
                   — добавляет sineWave, driverConfigJson, events, functions на тот же path
                3. configure_driver + driver_control start
                4. list_variables — проверка
                
                Альтернатива: create_object с templateId=virtual-lab-v1 (тот же apply при создании).
                Несколько mixin можно наслаивать, если модели не конфликтуют.
                
                Не путать с create_variable — mixin даёт целую схему + binding rules разом.
                """;
    }

    public static String mesReferenceLifecycle() {
        return """
                ## MES reference (application bundle)
                
                Только после deploy bundle пользователем — пути из get_example_bundle / list_objects, не из памяти.
                1. get_example_bundle appId=mes-reference sections=functions,blueprints
                2. Хост BFF = functions[].objectPath — SINGLETON-хаб root.platform.singleton-blueprints.<name>, не DEVICE;
                   DEVICE из alertRules[] — телеметрия и журнал событий
                3. list_functions objectPath=<hubPath> appId=mes-reference
                4. invoke_bff по functionName из каталога
                
                Паттерны: search_context query="mes-reference bundle" topic=application-principles
                """;
    }

    public static String modbusTcpDevice() {
        return """
                ## Modbus TCP device skeleton
                
                1. create_object parentPath=root.platform.devices name=modbus-tcp-01 type=DEVICE
                   templateId=device-v1, driverId=modbus-tcp, autoStartDriver=false
                2. set_variable name=driverConfigJson value={"host":"127.0.0.1","port":"502","unitId":"1"}
                3. set_variable name=driverPointMappingsJson value={"temperature":"40001"}
                4. configure_driver driverId=modbus-tcp autoStart=true
                5. finish
                """;
    }

    public static String virtualClusterMonitoring() {
        return """
                ## Virtual cluster — полный проект (3 устройства, hub, alert, dashboards, operator UI)
                
                Цель: кластер виртуальных устройств lab-профиля, ERROR когда все 3 sine > 0,
                overview + drill-down detail с графиками, авто-открытие в Operator UI.
                НЕ откладывай на «настройку в UI» — все шаги через инструменты.
                
                0. get_automation_schema topic=all (once)
                
                1. create_object parentPath=root.platform.devices name=virt-cluster type=CUSTOM
                   displayName=Virtual cluster folder
                2. Для dev-01, dev-02, dev-03:
                   create_object parentPath="""
                + VIRT_CLUSTER_FOLDER
                + """
                 name=dev-0N type=DEVICE displayName=Virt cluster dev-0N
                   templateId="""
                + LabBlueprintBootstrap.VIRTUAL_LAB_MODEL
                + """
                 driverId=virtual autoStartDriver=false
                   set_variable path=... name=driverConfigJson value="""
                + VIRT_CLUSTER_LAB_CONFIG
                + """
                
                   set_variable path=... name=driverPointMappingsJson value="""
                + LabBlueprintBootstrap.LAB_POINT_MAPPINGS
                + """
                
                   configure_driver devicePath=... driverId=virtual autoStart=true
                   Для каждого устройства и переменных sineWave, sawtoothWave, triangleWave:
                   configure_variable_history path=... name=<var> historyEnabled=true
                
                3. Hub (logic ≠ DEVICE): prefer ensure_singleton_instance blueprintName=virt-cluster-hub
                   (or create under root.platform.singleton-blueprints — NEVER type=DEVICE / CUSTOM hub under devices.*)
                   DEVICE children stay under """
                + VIRT_CLUSTER_FOLDER
                + """
                
                4. create_variable path="""
                + VIRT_CLUSTER_HUB
                + " name=member1Sine valueType=DOUBLE writable=false\n"
                + "   create_variable path="
                + VIRT_CLUSTER_HUB
                + " name=member2Sine valueType=DOUBLE writable=false\n"
                + "   create_variable path="
                + VIRT_CLUSTER_HUB
                + " name=member3Sine valueType=DOUBLE writable=false\n"
                + "   create_variable path="
                + VIRT_CLUSTER_HUB
                + " name=clusterError valueType=BOOLEAN writable=false\n"
                + "   create_binding_rule path="
                + VIRT_CLUSTER_HUB
                + " id=member1-sine targetVariable=member1Sine remoteObjectPath="
                + VIRT_CLUSTER_DEV_01
                + " remoteVariableName=sineWave expression=read(\""
                + VIRT_CLUSTER_DEV_01
                + "/sineWave\")\n"
                + "   create_binding_rule path="
                + VIRT_CLUSTER_HUB
                + " id=member2-sine targetVariable=member2Sine remoteObjectPath="
                + VIRT_CLUSTER_DEV_02
                + " remoteVariableName=sineWave expression=read(\""
                + VIRT_CLUSTER_DEV_02
                + "/sineWave\")\n"
                + "   create_binding_rule path="
                + VIRT_CLUSTER_HUB
                + " id=member3-sine targetVariable=member3Sine remoteObjectPath="
                + VIRT_CLUSTER_DEV_03
                + " remoteVariableName=sineWave expression=read(\""
                + VIRT_CLUSTER_DEV_03
                + "/sineWave\")\n"
                + "   create_binding_rule path="
                + VIRT_CLUSTER_HUB
                + " id=cluster-error targetVariable=clusterError expression="
                + "self.member1Sine[\"value\"] > 0 && self.member2Sine[\"value\"] > 0 && self.member3Sine[\"value\"] > 0\n"
                + """
                
                5. configure_alert name=virt-cluster-error
                   targetObjectPath="""
                + VIRT_CLUSTER_HUB
                + """
                 watchVariable=clusterError
                   conditionExpr=self.clusterError["value"] == true
                   eventName=virtClusterError enabled=true edgeTrigger=true
                
                6. create_object parentPath=root.platform.dashboards name=virt-cluster-overview type=DASHBOARD
                   displayName=Virtual cluster overview templateId=dashboard-v1
                7. set_dashboard_layout path="""
                + VIRT_CLUSTER_OVERVIEW
                + """
                 template=virtual-cluster-overview
                8. create_object parentPath=root.platform.dashboards name=virt-cluster-detail type=DASHBOARD
                   displayName=Virtual cluster detail templateId=dashboard-v1
                9. set_dashboard_layout path="""
                + VIRT_CLUSTER_DETAIL
                + """
                 template=virtual-cluster-detail
                   (detail widgets use selectionKey=device — открывается после клика по строке в overview)
                
                10. configure_operator_ui (creates operator app — do NOT create_object APPLICATION):
                    appId=virt-cluster title="Virtual cluster"
                    defaultDashboard="""
                + VIRT_CLUSTER_OVERVIEW
                + "\n"
                + "    dashboards=[{\"path\":\""
                + VIRT_CLUSTER_OVERVIEW
                + "\",\"title\":\"Overview\"},"
                + "{\"path\":\""
                + VIRT_CLUSTER_DETAIL
                + "\",\"title\":\"Device detail\"}]\n"
                + """
                    appId is a short id, NOT root.platform.operator-apps.*
                
                11. driver_control poll each device; list_variables on hub (clusterError)
                12. finish: summary + paths (folder, devices, hub, dashboards, alert, operator default)
                """;
    }

    public static String groundTruthGuide() {
        return """
                ## Ground truth — опирайся на дерево, не на выдуманные имена
                
                Документация (playbooks, recipes, briefing) ≠ состояние платформы. Каждый шаг создания/изменения
                должен ссылаться на объекты, уже возвращённые инструментами в этом ходе.
                
                **Порядок (обязателен для ВСЕХ типов объектов):**
                1. list_objects parent=<точная папка> — root.platform.workflows, root.platform.mimics, … (НЕ parent=root)
                2. create_object parentPath=<та же папка> name=… type=WORKFLOW|MIMIC|DASHBOARD|DEVICE|…
                3. configure/save на path из результата create_object — save_workflow_bpmn, save_mimic_diagram, set_dashboard_layout, configure_driver, …
                
                Примеры:
                - WORKFLOW: list_objects workflows → create_object WORKFLOW → save_workflow_bpmn → update_workflow_status → run_workflow
                - MIMIC: list_objects mimics → create_object MIMIC → save_mimic_diagram
                - DASHBOARD: list_objects dashboards → create_object DASHBOARD → set_dashboard_layout
                - DEVICE: list_objects devices → simulator create_virtual_device, or field create_object type=DEVICE → configure_driver → list_variables
                
                Дополнительно перед create:
                - search_objects / get_object — если пользователь назвал объект
                - list_mixin_blueprints + list_virtual_profiles — modelName/profile из ответа
                - list_variables path=<существующий DEVICE> — имена переменных для виджетов
                
                **Переиспользование:** если list_objects показал папку/устройство — работай с этим path.
                Если create_object вернул reused=true / already exists — это успех: configure_* / set_* / list_variables \
                на том же path. Не создавай снова и не чередуй create_object↔get_object.
                
                **Recipes:** search_platform_recipes даёт последовательность; подставляй пути из list_objects,
                не копируй примерные имена из catalog буквально.
                """;
    }

    public static String projectBlueprintGuide() {
        return "## Project blueprint (8 layers, end-to-end)\n\n"
                + "Используй как каркас для новых решений. Не перескакивай через слои.\n\n"
                + "0. **Ground truth**: list_objects / search_objects / list_mixin_blueprints — зафиксируй реальные paths "
                + "и modelName из ответов tools (см. groundTruthGuide). Playbook-пути — только примеры.\n"
                + "1. **Intent + scope**: зафиксируй цель, бизнес-события, naming/path policy на основе существующего дерева.\n"
                + "2. **Model strategy**: выбери INSTANCE vs MIXIN vs SINGLETON "
                + "(см. get_automation_schema topic=instanceTypes).\n"
                + "3. **Source layer**: устройства/драйверы/телеметрия (DEVICE, configure_driver, list_variables).\n"
                + "4. **Aggregation layer**: non-DEVICE hub — SINGLETON orchestrator "
                + "(prefer singleton-blueprints) **or** INSTANCE twin; create_variable + create_binding_rule. "
                + "Never ObjectType.DEVICE for the hub.\n"
                + "5. **Alert layer**: configure_alert на hub/device переменных.\n"
                + "6. **Correlation layer**: configure_correlator для pattern/action цепочек.\n"
                + "7. **Operator layer**: DASHBOARD + MIMIC + REPORT + configure_operator_ui.\n"
                + "8. **Validation layer**: poll/list_variables/get_mimic_diagram/list_automation и только потом finish.\n\n"
                + "Alert + correlator chain (референсный паттерн):\n"
                + "telemetry -> hub computed variable -> configure_alert emits event -> configure_correlator consumes pattern\n"
                + "-> FIRE_EVENT / RUN_WORKFLOW / OPEN_OPERATOR_REPORT.\n\n"
                + "Полный пример проекта: см. playbook virtualClusterMonitoring() и "
                + "get_automation_schema topic=platformMaster.\n";
    }

    public static String instanceTypesGuide() {
        return """
                ## INSTANCE vs MIXIN vs SINGLETON (decision tree)

                1) Нужен готовый шаблон "создать экземпляр из каталога" (в т.ч. digital twin с логикой на каждом инстансе)?
                   -> **INSTANCE**
                   tools: list_instance_types -> instantiate_instance_type
                   (twin may parent DEVICE children; hub/twin itself is NOT ObjectType.DEVICE)

                2) Нужно обогатить уже существующий objectPath (добавить variables/events/functions)?
                   -> **MIXIN**
                   tools: list_mixin_blueprints -> apply_mixin_blueprint

                3) Нужен уникальный оркестратор (один live-хаб на решение/кластер)?
                   -> **SINGLETON**
                   path: prefer root.platform.singleton-blueprints.{name}
                   tools: list_singleton_blueprints -> ensure_singleton_instance
                   Cluster may also place non-DEVICE hub under devices tree with DEVICE kids (path = implementation choice).
                   NEVER type the logic/hub object as DEVICE.

                Quick flow:
                - Сначала покажи каталоги: list_instance_types, list_mixin_blueprints, list_singleton_blueprints.
                - Затем выбери один путь и НЕ смешивай INSTANCE/SINGLETON вслепую на одном объекте.
                - После инстанцирования/применения модели: configure_driver + list_variables (verification).
                """;
    }

    public static String objectTypesMatrixGuide() {
        return "## ObjectType creation matrix\n\n"
                + "| ObjectType | Parent path | Typical template/model | Primary tools |\n"
                + "|------------|-------------|------------------------|---------------|\n"
                + "| DEVICE | root.platform.devices | snmp-agent-v1 / virtual-lab-v1 | "
                + "create_object, create_virtual_device, configure_driver |\n"
                + "| SINGLETON hub | root.platform.singleton-blueprints | SINGLETON blueprint | "
                + "ensure_singleton_instance, create_variable, create_binding_rule |\n"
                + "| CUSTOM | root.platform.devices.* (folder) / queries | — | "
                + "create_object (folder or object-query only; not app hub) |\n"
                + "| DASHBOARD | root.platform.dashboards | dashboard-v1 | "
                + "create_object, set_dashboard_layout, add_dashboard_widget |\n"
                + "| MIMIC | root.platform.mimics | mimic-v1 | "
                + "create_object, save_mimic_diagram, get_mimic_diagram |\n"
                + "| ALERT | " + AutomationTreeService.ALERT_RULES_ROOT + " | alert-rule-v1 | configure_alert |\n"
                + "| CORRELATOR | " + AutomationTreeService.CORRELATORS_ROOT + " | correlator-v1 | configure_correlator |\n"
                + "| WORKFLOW | root.platform.workflows | workflow-v1 | "
                + "create_object, save_workflow_bpmn, run_workflow |\n"
                + "| REPORT | root.platform.reports | report-v1 / tree-variables-report-v1 | configure_report, run_report |\n"
                + "| Object query | " + com.ispf.server.query.ObjectQueryCatalog.QUERIES_ROOT + " | CUSTOM + run (object-query) | functions/invoke?name=run |\n"
                + "| EVENT_FILTER | " + com.ispf.server.eventfilter.EventFilterObjectService.EVENT_FILTERS_ROOT + " | event-filter-v1 | create_object |\n"
                + "| SCHEDULE | root.platform.schedules or app tree | schedule-v1 | create_object, configure_schedule |\n"
                + "| DATA_SOURCE | root.platform.data-sources | data-source-v1 | create_object, test connection |\n"
                + "| APPLICATION | root.platform.applications | bundle manifest | register_application, import_package |\n"
                + "| FUNCTION | SINGLETON hub or INSTANCE twin — never DEVICE | script/java | "
                + "deploy_tree_function / deploy_app_function hostKind=SINGLETON|INSTANCE |\n";
    }

    public static String platformObjectTypesGuide() {
        return AgentObjectTreeGuide.referenceText();
    }

    public static String miniTecReference() {
        return """
                ## Application bundle deploy (пример: mini-tec)
                
                Голая платформа не содержит mini-tec — только после import_package / deploy API.
                1. search_context query="mini-tec application bundle deploy"
                2. get_example_bundle appId=mini-tec
                3. validate_bundle → import_package (или POST /api/v1/applications/mini-tec/deploy)
                4. list_objects parentPath=root.platform — пути только из ответа tools
                """;
    }

    public static String scadaMimicGuide() {
        return """
                ## SCADA mimic (MIMIC objects + scada-mimic widget)
                
                search_context query=mimic topic=scada for diagramJson v2, editor tools, REST API.
                
                ### Concepts
                - Object type MIMIC at root.platform.mimics.* (template mimic-v1)
                - Dashboard widget scada-mimic: mimicPath OR inline diagramJson; prefer reusable MIMIC object
                - Bindings: objectPath + variableName + valueField + transform (number|bool|string)
                - diagramJson version 2 only; symbols in apps/web-console/src/scada/symbols/
                
                ### Anonymization
                Diagram labels: generic titles only — no real company names or personal data in user-facing text.
                
                ### Reference applications
                Именованные SCADA-приложения (tank-farm, pipeline-scada, …) — только после bundle deploy.
                search_context query="<appId> scada bundle" → get_example_bundle → list_objects после import.
                
                ### Agent workflow: new mimic on bare platform
                1. list_mimic_symbols — pick symbolId values (tank.vertical, valve.gate, label, pipe.segment, …)
                2. list_objects parentPath=root.platform.mimics
                3. create_object parentPath=root.platform.mimics type=MIMIC templateId=mimic-v1 name=<id>
                4. list_variables path=<devicePath> — bindings только на реальные переменные
                5. **save_mimic_diagram** path=<mimicPath> elements=[...] — REQUIRED; elementCount>0
                6. get_mimic_diagram path=<mimicPath> — verify
                7. create_object DASHBOARD → add_dashboard_widget type=scada-mimic mimicPath=<mimicPath>
                
                Minimal element shape:
                {"id":"t1","symbolId":"tank.vertical","layerId":"layer-default","x":100,"y":80,
                 "bindings":{"fillLevel":{"objectPath":"<devicePath>","variableName":"<var>","valueField":"value","transform":"number"}}}
                """;
    }

    public static String widgetCatalogGuide() {
        return AgentWidgetCatalog.referenceText();
    }

    public static String widgetPropertiesGuide() {
        return AgentWidgetPropertiesGuide.referenceText();
    }

    public static String reportsGuide() {
        return """
                ## Reports (REQ-PF-12)

                Tree-first REPORT objects under root.platform.reports.*.

                ### Tools (use these — do not invent REST paths)
                - list_reports — catalog under root.platform.reports
                - get_report_schema path=... — definition, columns, exportFormats, yargPlaceholders
                - run_report path=... parameters={} — preview rows before wiring UI
                - configure_report — create/update SQL or tree-variables report
                - create_object parentPath=root.platform.reports type=REPORT (prefer configure_report)
                - add_dashboard_widget type=report reportPath=...
                - configure_operator_ui — manifest screens with report
                - get_automation_schema topic=report — this guide

                ### Report types
                - **sql** (report-v1): dataSourcePath → root.platform.data-sources.*, SELECT query, ? parameters, columns
                - **tree-variables** (tree-variables-report-v1): devicePathPattern (glob), variableName, columns

                ### Tree-variables reports
                configure_report reportType=tree-variables devicePathPattern=root.platform.devices.* variableName=<from list_variables>
                run_report preview перед add_dashboard_widget type=report.
                  columns=[{field:devicepath,label:"Device path"},{field:online,label:Online},{field:lastseen,label:"Last seen"}]
                sql:
                  reportId=<id> reportType=sql dataSourcePath=<from list_objects data-sources>
                  query="SELECT col1, col2 FROM my_table WHERE status = ?"
                  parameters=["status"] columns=[{field:col1,label:Code},{field:col2,label:Status}]

                ### Dashboard widget type=report
                - reportPath (required)
                - parametersJson — static run params
                - contextParamsJson — {reportParam: sessionParamKey}
                - Export buttons in widget are optional; user exports via Report Builder too

                ### YARG templates (PDF/XLSX/HTML)
                - Upload .xls/.docx in Report Builder → Шаблон YARG (agent cannot upload binary files)
                - Named range **Band1** on the data row in Excel
                - Placeholders must match report column **field** names in UPPERCASE:
                  Excel (.xls): ${DEVICEPATH} or ${Band1.DEVICEPATH} (server rewrites Band1. for Excel)
                  Word (.docx): ${Band1.DEVICEPATH}
                - get_report_schema returns yargPlaceholders for exact field names
                - Column field names in report definition MUST match template placeholders
                - Without template: CSV + table XLSX/HTML; with .xls template: styled PDF/XLSX

                ### Bundle manifest
                reports[] with reportId, title, query OR reportType=tree-variables + devicePathPattern + variableName

                ### Playbook: report on dashboard
                1. list_reports or get_report_schema path=...
                2. run_report to verify data
                3. add_dashboard_widget widget={type:report, reportPath, title}
                4. finish — tell user Report Builder path for template/export

                ### Playbook: new tree-variables report for devices
                1. list_variables on sample device to pick variableName
                2. configure_report reportType=tree-variables ...
                3. run_report preview
                4. optional: add_dashboard_widget or configure_operator_ui
                """;
    }

    public static String platformMasterGuide() {
        return """
                ## Platform master index (agent tools by area)
                
                **Discovery:** search_context, list_drivers, get_driver_help, list_examples, get_example_bundle, list_object_blueprints
                
                **Models (MIXINs):** list_mixin_blueprints, get_object_blueprint, apply_mixin_blueprint
                — enrich DEVICE/CUSTOM with variables, events, functions (virtual-lab-v1, virtual-unified-v1, …)
                
                **Object tree:** list_objects, get_object, create_object, delete_object, search_objects, search_by_haystack_tags
                list_variables, describe_variables, set_variable, create_variable
                
                **Devices/drivers:** configure_driver, driver_control, configure_variable_history, create_virtual_device
                
                **Bindings/rules:** create_binding_rule, list_binding_rules, configure_platform_context_rule, create_binding_rule read/CEL
                
                **Dashboards/HMI:** get_dashboard_layout, set_dashboard_layout template=, add_dashboard_widget, get_widget_catalog
                configure_operator_ui, configure_platform_context_rule (drill-down, visibility)
                
                **SCADA mimic:** list_mimic_symbols → create_object MIMIC → save_mimic_diagram elements[] → get_mimic_diagram
                → add_dashboard_widget type=scada-mimic mimicPath=...
                
                **Reports:** list_reports, get_report_schema, run_report, configure_report, add_dashboard_widget type=report
                
                **Automation:** configure_alert, configure_correlator, list_automation, get_automation_schema
                
                **Workflows:** create_object WORKFLOW → save_workflow_bpmn → update_workflow_status ACTIVE → run_workflow
                list_workflow_instances, signal_workflow_instance, cancel_workflow_instance
                
                **Applications (REST D):** register_application → application_data_migrate → deploy_app_binding / deploy_app_function
                validate_bundle → dry_run_deploy → import_package; export_application_bundle, rollback_application_deploy
                
                **Schedules:** list_platform_schedules, configure_platform_schedule (intervalMs + invoke function)
                
                **Functions/events:** list_functions, get_function, invoke_bff, invoke_tree_function, fire_event, list_events
                
                **Tree functions (script + Java):** get_function_template → deploy_tree_function → invoke_tree_function
                Application BFF: deploy_app_function sourceType=script only
                
                **Semantic/timezone:** export_haystack, resolve_timezone, search_by_haystack_tags
                
                Always finish end-to-end with tools — never defer to manual UI when a tool exists.
                get_automation_schema topic=<area> for detailed field reference.
                """;
    }

    public static String workflowGuide() {
        return """
                ## Workflows (BPMN on tree)
                
                ### Tools
                - create_object parentPath=root.platform.workflows type=WORKFLOW templateId=workflow-v1
                - get_workflow path=... — bpmnXml, status, instanceState
                - save_workflow_bpmn path=... bpmnXml=<BPMN 2.0 XML>
                - update_workflow_status path=... status=ACTIVE|INACTIVE|DRAFT
                - run_workflow path=... triggerObjectPath=... (optional)
                - list_workflow_instances path=...
                - signal_workflow_instance instanceId=... signal=...
                - cancel_workflow_instance instanceId=... reason=...
                - list_work_queue — operator open user tasks
                
                ### Agent workflow
                1. create_object WORKFLOW
                2. save_workflow_bpmn with start → serviceTask/userTask → end
                3. update_workflow_status ACTIVE
                4. run_workflow to test; list_workflow_instances for instanceId
                5. configure_correlator action=RUN_WORKFLOW for event-driven start (optional)
                6. add_dashboard_widget type=work-queue for operator tasks (optional)
                
                BPMN service tasks can invoke tree functions (see WORKFLOWS.md in search_context query=workflows topic=workflows).
                """;
    }

    public static String applicationLifecycleGuide() {
        return """
                ## Application lifecycle (bundle + REST D)
                
                ### Full bundle path (production)
                1. get_example_bundle appId=mes-reference sections=[manifest,migrations,functions]
                2. validate_bundle appId=... manifest={...}
                3. dry_run_deploy appId=... manifest={...}
                4. import_package appId=... manifest={...}
                5. configure_operator_ui from manifest operatorUi
                
                ### Incremental REST D tools
                - register_application appId displayName tablePrefix schemaName
                - application_data_status appId
                - application_data_migrate appId version scripts=[{id,sql}]
                - application_data_seed appId profile=...
                - deploy_app_binding appId objectPath variable query refreshIntervalMs
                - deploy_app_function appId objectPath functionName sourceType sourceBody
                - list_app_bindings appId
                - export_application_bundle appId
                - rollback_application_deploy appId version
                - pull_application_from_tree appId sections=[dashboards,workflows,...]
                - list_applications
                
                After any deploy: list_variables / invoke_bff to verify tree paths.
                
                ### SQL CRUD mini-app (table + add/delete on dashboard)
                1. register_application appId=employees-app displayName=Employees tablePrefix=emp_
                2. application_data_migrate scripts=[{id:employees,sql:"CREATE TABLE IF NOT EXISTS emp_employees (id SERIAL PRIMARY KEY, fio TEXT NOT NULL, position TEXT NOT NULL)"}]
                   — never use schema-qualified table names; never create table named like app_* (that is the schema)
                3. configure_report reportId=employees-list reportType=sql
                     dataSourcePath=root.platform.data-sources.employees-app
                     query="SELECT id, fio, position FROM emp_employees ORDER BY id"
                     — for listing rows on HMI use widget type=report (NOT object-table)
                4. deploy_app_function addEmployee / deleteEmployee with sourceBody steps using **sql**+**var** (not query), always end with return.fields
                   Example add:
                   {"steps":[{"type":"exec","sql":"INSERT INTO emp_employees (fio, position) VALUES (?, ?)","params":["${input.fio}","${input.position}"]},{"type":"return","fields":{"ok":true}}]}
                5. create_object DASHBOARD + set_dashboard_layout widgets: report + function-form (add) + function-form (delete with id field)
                6. configure_operator_ui defaultDashboard=...
                
                object-table is for **tree children** (devices/objects), not SQL rows.
                """;
    }

    public static String platformRuleGuide() {
        return """
                ## Platform rules (dashboard context + events, ADR-0019)
                
                ### Dashboard visibility / drill-down
                - configure_platform_context_rule on DASHBOARD object
                - targetKind=context contextPath=params.mode (or selection.*)
                - expression: CEL string result; condition uses context.selection.* and read(path/var)
                - onContextChange=true (default)
                
                ### Variable binding (devices, SINGLETON hubs)
                - create_binding_rule path=... targetKind=variable targetVariable=... expression=...
                - Cross-device: activator `{ "ref": "remotePath/variableName" }` or remoteObjectPath + remoteVariableName
                - read(otherPath/varName) in expression for computed values
                
                ### Rolling / 1-minute average (historian — ADR-0041)
                - Prefer create_binding_rule **ruleKind=historian** + windowBucket=1m (or 5m)
                  expression=`avg(root.platform.devices.dev-01/sineWave, 1m)` targetVariable=avg1m
                - Prerequisite: configure_variable_history on the **source** variable
                - Then reactive threshold (e.g. cluster-error): `self.avg1m["value"] > 0`
                  (or average of several avg vars). Never put avg() into a reactive CEL rule.
                - NEVER apply_mixin_blueprint rolling-avg-v1 for this; NEVER invent derivedValue + cast hacks.
                
                ### Event side-effects
                - create_binding_rule targetKind=event eventName=... expression=...
                
                ### Inspect
                - list_binding_rules path=...
                - get_automation_schema topic=platform-rule | binding
                
                Pair with object-table rowTargetDashboard + selectionKey for drill-down dashboards.
                """;
    }

    public static String scheduleGuide() {
        return """
                ## Platform schedules (root.platform.schedules)
                
                ### Tools
                - list_platform_schedules
                - configure_platform_schedule scheduleId intervalMs objectPath functionName
                  (create) OR path=... (update)
                
                ### Agent workflow
                1. list_functions on target object — pick functionName
                2. configure_platform_schedule scheduleId=my-poll intervalMs=60000 objectPath=... functionName=...
                3. list_platform_schedules to verify enabled=true
                
                Schedules invoke tree functions periodically. Prefer bundle schedules[] for repeatable deploys.
                Do not set_variable actionJson and actionType one after another. configure_platform_schedule
                writes an invoke pair. A write_point payload is accepted only after actionType is write_point;
                bundle upsert stores that pair in one call.
                """;
    }

    public static String functionsGuide() {
        return """
                ## Object-tree functions (script + Java)
                
                ### Tools
                - get_function_template topic=java|script|comparison — skeleton and rules
                - deploy_tree_function path functionName sourceType sourceBody inputSchema outputSchema
                - invoke_tree_function path functionName inputRows={} — test after deploy
                - list_functions / get_function — inspect existing
                - deploy_app_function — application BFF **script only** (SQL steps, app schema)
                
                ### When to use Java vs script
                | sourceType | Use for |
                |------------|---------|
                | **java** | Typed logic, math, conditions; compiles on save (ObjectJavaFunction) |
                | **script** | SQL (selectOne/exec), readVariable, invoke_function, workflow-style steps |
                | **(none)** | Built-in platform handlers by name (acknowledgeAlarm, calculate, …) |
                
                ### Where functions live
                Host = SINGLETON hub or INSTANCE twin; DEVICE is for drivers and telemetry.
                Threshold → alarm is configure_alert (ALERT + CEL); a live computed value is a binding rule — not a function.
                
                ### Java deploy example
                get_function_template topic=java
                deploy_tree_function path=<hubPath> functionName=pumpEfficiency
                  sourceType=java
                  inputSchema={fields:[{name:flow,type:DOUBLE},{name:head,type:DOUBLE},{name:power,type:DOUBLE}]}
                  outputSchema={fields:[{name:efficiency,type:DOUBLE}]}
                  sourceBody=\"\"\"
                  import com.ispf.core.function.ObjectJavaFunction;
                  import com.ispf.core.function.JavaFunctionContext;
                  import com.ispf.core.model.*;
                  import java.util.Map;
                  public class PumpEfficiencyFn implements ObjectJavaFunction {
                    public DataRecord invoke(DataRecord input, JavaFunctionContext ctx) {
                      Map<String, Object> row = input.firstRow();
                      double flow = ((Number) row.get("flow")).doubleValue();   // m3/h
                      double head = ((Number) row.get("head")).doubleValue();   // m
                      double power = ((Number) row.get("power")).doubleValue(); // kW, shaft
                      double efficiency = power > 0 ? flow * head / (367.0 * power) : 0.0;
                      return DataRecord.single(
                        DataSchema.builder("out").field("efficiency", FieldType.DOUBLE).build(),
                        Map.of("efficiency", efficiency));
                    }
                  }
                  \"\"\"
                invoke_tree_function path=<hubPath> functionName=pumpEfficiency inputRows=[{flow:120,head:45,power:20}]
                
                ### Script deploy example
                deploy_tree_function sourceType=script sourceBody={"steps":[{"type":"return","fields":{"ok":true}}]}
                
                App SQL script (deploy_app_function) — keys are **sql** and **var**, never **query**:
                {"steps":[
                  {"type":"selectMany","var":"rows","sql":"SELECT id, name FROM emp_item ORDER BY id"},
                  {"type":"return","fields":{"rows":"${rows}"}}
                ]}
                Writes: {"type":"exec","sql":"INSERT ... VALUES (?, ?)","params":["${input.a}","${input.b}"]} then return.fields.
                Must include at least one return step with fields object.
                
                search_context query=functions topic=functions for full OBJECT_FUNCTIONS.md (Java security limits, script steps).
                """;
    }
}
