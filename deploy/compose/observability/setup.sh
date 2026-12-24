#!/bin/bash
# One-shot: installs the index template and imports the Kibana objects. Safe to rerun.
set -euo pipefail

curl -fsS -X PUT http://elasticsearch:9200/_index_template/bms-logs \
  -H 'Content-Type: application/json' --data-binary @/setup/index-template.json
echo

# The import API answers 200 even when single objects fail, so check the body.
result=$(curl -fsS -X POST 'http://kibana:5601/api/saved_objects/_import?overwrite=true' \
  -H 'kbn-xsrf: true' --form file=@/setup/saved-objects.ndjson)
echo "$result"
[[ $result == *'"success":true'* ]]
