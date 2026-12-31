#!/bin/bash
# Record REAL data minutes before the test: TDX road data (no key needed for a few calls a day)
# and CWA weather with the public test key from data.gov.tw. The stand-in server serves these files.
set -u
mkdir -p tdx_real; cd tdx_real
B=https://tdx.transportdata.tw/api/basic
# 阿量's own TDX key from the repo's encrypted secrets (never printed); without it TDX answers 401
AUTH=()
if [ -n "${TDX_CLIENT_ID:-}" ] && [ -n "${TDX_CLIENT_SECRET:-}" ]; then
  tok=$(curl -s -m 60 -X POST https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token \
        --data-urlencode grant_type=client_credentials --data-urlencode "client_id=$TDX_CLIENT_ID" --data-urlencode "client_secret=$TDX_CLIENT_SECRET" \
        | python3 -c "import sys,json; print(json.load(sys.stdin).get('access_token',''))" 2>/dev/null)
  echo "TDX sign-in with the key from the repo secrets: $([ -n "$tok" ] && echo ok || echo failed)" | tee -a capture.txt
  [ -n "$tok" ] && AUTH=(-H "authorization: Bearer $tok")
else
  echo "TDX: no key in the repo secrets" | tee -a capture.txt
fi
for p in v1/Traffic/RoadEvent/LiveEvent/Freeway v1/Traffic/RoadEvent/LiveEvent/Highway v2/Road/Traffic/Live/Freeway v2/Road/Traffic/Live/Highway v2/Road/Traffic/SectionShape/Freeway v2/Road/Traffic/SectionShape/Highway; do
  n=$(echo $p | tr '/' '_').json
  for t in 1 2 3 4 5 6; do
    code=$(curl -s -m 120 -o $n -w "%{http_code}" --compressed "${AUTH[@]}" "$B/$p?%24format=JSON")
    [ "$code" = 200 ] && break
    # 429 = too many requests on this key: wait as TDX asks (about a minute) and try again
    [ "$code" = 429 ] && sleep 65 || sleep 10
  done
  echo "TDX $p -> $code $(stat -c %s $n 2>/dev/null)" | tee -a capture.txt
  sleep 5
done
K=rdec-key-123-45678-011121314
C=https://opendata.cwa.gov.tw/api/v1/rest/datastore
GEO="&GeoInfo=Coordinates,CountyName"
get() { code=$(curl -s -m 90 -o cwa_$1.json -w "%{http_code}" --compressed -G "$C/$1" --data-urlencode "Authorization=$K" --data-urlencode "format=JSON" $2); echo "CWA $1 -> $code $(stat -c %s cwa_$1.json)" | tee -a capture.txt; }
get O-A0002-001 "--data-urlencode RainfallElement=Past10Min,Past1hr --data-urlencode GeoInfo=Coordinates,CountyName"
get O-A0001-001 "--data-urlencode WeatherElement=Weather,AirTemperature --data-urlencode GeoInfo=Coordinates,CountyName"
get O-A0003-001 "--data-urlencode WeatherElement=Weather,VisibilityDescription,AirTemperature --data-urlencode GeoInfo=Coordinates,CountyName"
get W-C0033-001 ""
get F-D0047-089 "--data-urlencode ElementName=溫度,天氣現象,3小時降雨機率"
date -u +%FT%TZ > captured_at.txt
