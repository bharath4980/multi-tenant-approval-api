#!/usr/bin/env bash
# Walks through a full approval flow against a running API (default http://localhost:8080).
# Requires: curl, jq.   Usage: ./scripts/demo.sh [base-url]
set -euo pipefail
BASE="${1:-http://localhost:8080}"
SLUG="acme-$RANDOM"
PW="demo-password-123"

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
post() { curl -sS -X POST "$BASE$1" -H 'Content-Type: application/json' "${@:3}" -d "$2"; }
login() { post /api/auth/login "{\"tenant\":\"$SLUG\",\"email\":\"$1\",\"password\":\"$PW\"}" | jq -r .accessToken; }

printf 'Waiting for %s to be ready' "$BASE"
for i in $(seq 1 60); do
  if curl -fsS "$BASE/actuator/health/readiness" >/dev/null 2>&1; then echo " ok"; break; fi
  if [ "$i" -eq 60 ]; then echo; echo "API did not become ready in 120s" >&2; exit 1; fi
  printf '.'; sleep 2
done

say "Register tenant '$SLUG' with an admin"
post /api/tenants "{\"name\":\"Acme Corp\",\"slug\":\"$SLUG\",\"adminEmail\":\"admin@acme.test\",\"adminName\":\"Ada Admin\",\"adminPassword\":\"$PW\"}" | jq .
ADMIN=$(login admin@acme.test)

say "Create users (employee, manager, finance)"
for u in "emp@acme.test:EMPLOYEE" "mgr@acme.test:MANAGER" "fin@acme.test:FINANCE"; do
  post /api/users "{\"email\":\"${u%%:*}\",\"displayName\":\"${u%%@*}\",\"password\":\"$PW\",\"role\":\"${u##*:}\"}" \
    -H "Authorization: Bearer $ADMIN" | jq -c '{email, role}'
done
EMP=$(login emp@acme.test); MGR=$(login mgr@acme.test); FIN=$(login fin@acme.test)

say "Create expense workflow: MANAGER from 0, FINANCE from 1000, DIRECTOR from 10000"
WF=$(post /api/workflows '{"name":"Expense approval","requestType":"EXPENSE","steps":[
  {"name":"Manager review","approverRole":"MANAGER","minAmount":0},
  {"name":"Finance review","approverRole":"FINANCE","minAmount":1000},
  {"name":"Director sign-off","approverRole":"DIRECTOR","minAmount":10000}]}' -H "Authorization: Bearer $ADMIN")
echo "$WF" | jq -c '{id, steps: [.steps[] | {stepOrder, approverRole, minAmount}]}'
WF_ID=$(echo "$WF" | jq -r .id)

say "Employee submits a 2,500 USD expense (routed to MANAGER then FINANCE)"
KEY="demo-$(date +%s)-$RANDOM"
BODY="{\"workflowId\":\"$WF_ID\",\"title\":\"Conference trip\",\"amount\":2500,\"currency\":\"USD\"}"
REQ=$(post /api/requests "$BODY" -H "Authorization: Bearer $EMP" -H "Idempotency-Key: $KEY")
echo "$REQ" | jq -c '{id, status, currentStepOrder, version, route: [.steps[].approverRole]}'
REQ_ID=$(echo "$REQ" | jq -r .id)

say "Client retries the same call (same Idempotency-Key) -> same request, no duplicate"
curl -sS -i -X POST "$BASE/api/requests" -H 'Content-Type: application/json' -H "Authorization: Bearer $EMP" \
  -H "Idempotency-Key: $KEY" -d "$BODY" | grep -iE '^(HTTP|idempotent-replayed)'
curl -sS "$BASE/api/requests?view=mine" -H "Authorization: Bearer $EMP" | jq -c '{totalElements}'

say "Manager's inbox, then approve at version 0"
curl -sS "$BASE/api/requests?view=pending" -H "Authorization: Bearer $MGR" | jq -c '[.items[] | {id, title, amount}]'
post "/api/requests/$REQ_ID/approve" '{"version":0,"comment":"Looks fine"}' -H "Authorization: Bearer $MGR" \
  | jq -c '{status, currentStepOrder, version}'

say "Finance approves with a stale version (0) -> 409 STALE_VERSION"
post "/api/requests/$REQ_ID/approve" '{"version":0}' -H "Authorization: Bearer $FIN" | jq -c '{status, code, detail}'

say "Finance approves with the current version (1) -> APPROVED"
post "/api/requests/$REQ_ID/approve" '{"version":1,"comment":"Within budget"}' -H "Authorization: Bearer $FIN" \
  | jq -c '{status, version}'

say "Audit history"
curl -sS "$BASE/api/requests/$REQ_ID/audit" -H "Authorization: Bearer $EMP" \
  | jq -c '.[] | {action, fromStatus, toStatus, stepOrder, comment}'

say "A second tenant cannot see this request (row-level security) -> 404"
SLUG2="globex-$RANDOM"
post /api/tenants "{\"name\":\"Globex\",\"slug\":\"$SLUG2\",\"adminEmail\":\"admin@globex.test\",\"adminName\":\"G\",\"adminPassword\":\"$PW\"}" >/dev/null
OTHER=$(post /api/auth/login "{\"tenant\":\"$SLUG2\",\"email\":\"admin@globex.test\",\"password\":\"$PW\"}" | jq -r .accessToken)
curl -sS "$BASE/api/requests/$REQ_ID" -H "Authorization: Bearer $OTHER" | jq -c '{status, code}'

say "Done. Metrics: $BASE/actuator/prometheus  Grafana: http://localhost:3000"
