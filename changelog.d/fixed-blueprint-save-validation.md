### Fixed

- **Blueprint save** — Creating or updating a blueprint now rejects an unreadable or non-boolean `suitabilityExpression`, a negative `historyRetentionDays`, an enabled reevaluation with no triggers, an unreadable function body, an unreadable binding expression, an unreadable alert condition or trigger message, a non-SELECT SQL template, and a SQL template whose data source does not exist. The blueprint is not stored. A blank suitability expression stays allowed. An explicit reevaluation trigger is stored as sent. An unknown trigger is still rejected.
