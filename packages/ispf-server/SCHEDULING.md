# Resource-constrained scheduling

POST /api/v1/sim/schedules requires read and write access to the model and a completed run belonging to that model. The run is a provenance reference. The application supplies the operation definitions and unit conversions. The server validates the generic problem and runs CP-SAT through the platform job queue. The API returns a jobId. GET /api/v1/sim/schedules?modelPath=...&runId=... returns the latest ten submissions with their inputs, state and available results. A schedule is a proposal, with no automatic write-back.

Example request using a model path and run ID supplied by the caller

```json
{
  "modelPath": "<model path>",
  "runId": "<completed run UUID>",
  "input": {
    "horizon": 480,
    "goal": "weight",
    "capacities": {"machine": 1, "operator": 2},
    "outages": [{"key":"machine","start":120,"end":150,"amount":1}],
    "tasks": [
      {"id":1,"release":0,"deadline":480,"duration":60,"weight":1,
       "starts":[{"start":0,"end":420}],
       "uses":[{"key":"machine","offset":0,"duration":60,"amount":1}],
       "after":[]},
      {"id":2,"release":0,"deadline":480,"duration":30,"weight":5,
       "starts":[{"start":0,"end":450}],
       "uses":[{"key":"operator","offset":0,"duration":30,"amount":2}],
       "after":[1]}
    ]
  }
}
```

All times use the same integer unit chosen by the caller. Windows are ordered half-open ranges of permitted **start** times. An empty list excludes that task. Deadline bounds completion. Task IDs must be unique and dependencies must refer to earlier tasks in the array. Selecting a dependent task requires selecting and finishing all its predecessors first. Tasks are optional and non-preemptive. Resource usage can cover part of the task. Overlapping usage adds up. Outages consume capacity.

The objective maximizes completed task count (count) or total integer weight (weight). For equal primary scores, the solver minimizes the sum of completion times. OPTIMAL means proven under the submitted constraints. FEASIBLE may leave room for improvement. The solver uses one search worker and a five-second search limit. The current bounds are 1,000 tasks, 500 resource groups, 200 outages and 30,000 combined windows, uses and dependencies. Keep the platform job worker enabled and allow the native OR-Tools runtime to extract libraries on the server. No browser runtime is required.
