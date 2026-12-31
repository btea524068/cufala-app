#!/bin/bash
# Can the test machine read real TDX road data without a key, CWA weather with the test key, and real driving routes?
mkdir -p probe_out; cd probe_out
bash ../ci/capture_data.sh
code=$(curl -s -m 30 -o osrm.json -w "%{http_code}" "https://router.project-osrm.org/route/v1/driving/120.5418,24.0809;120.5385,24.0780?overview=full&geometries=geojson")
echo "osrm $code $(stat -c %s osrm.json)" | tee -a index.txt
cp tdx_real/capture.txt . 2>/dev/null
for f in tdx_real/*.json; do s=$(stat -c %s $f); head -c 3000 $f > $(basename $f).head; done
python3 - <<'PY'
import json,glob
for f in glob.glob('tdx_real/*.json'):
    try:
        d=json.load(open(f)); print(f, {k:(len(v) if isinstance(v,(list,dict)) else v) for k,v in d.items()} if isinstance(d,dict) else type(d))
    except Exception as e: print(f, 'not json', e)
PY
rm -rf tdx_real
ls -la
