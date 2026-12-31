#!/bin/bash
# Record REAL data minutes before the test: TDX road data (no key needed for a few calls a day)
# and CWA weather with the public test key from data.gov.tw. The stand-in server serves these files.
set -u
mkdir -p tdx_real; cd tdx_real
B=https://tdx.transportdata.tw/api/basic
for p in v1/Traffic/RoadEvent/LiveEvent/Freeway v1/Traffic/RoadEvent/LiveEvent/Highway v2/Road/Traffic/Live/Freeway v2/Road/Traffic/Live/Highway v2/Road/Traffic/SectionShape/Freeway v2/Road/Traffic/SectionShape/Highway; do
  n=$(echo $p | tr '/' '_').json
  for t in 1 2 3; do
    code=$(curl -s -m 90 -o $n -w "%{http_code}" --compressed "$B/$p?%24format=JSON")
    [ "$code" = 200 ] && break
    sleep 10
  done
  echo "TDX $p -> $code $(stat -c %s $n 2>/dev/null)" | tee -a capture.txt
  sleep 3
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
