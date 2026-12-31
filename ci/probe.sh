#!/bin/bash
# Why does the CWA demo key get 401 from the app's key check? Try the same URL with small differences.
mkdir -p probe_out; cd probe_out
K=rdec-key-123-45678-011121314
C=https://opendata.cwa.gov.tw/api/v1/rest/datastore
t() { code=$(curl -s -m 40 -o body.txt -w "%{http_code}" -A "$2" "$1"); echo "$code | UA=$2 | ${1/$K/KEY} | $(head -c 150 body.txt)" >> index.txt; }
t "$C/W-C0033-001?Authorization=$K&format=JSON&limit=1" "curl"
t "$C/W-C0033-001?Authorization=$K&format=JSON" "curl"
t "$C/W-C0033-001?Authorization=$K&format=JSON&limit=1" "Dalvik/2.1.0 (Linux; U; Android 16; sdk_gphone64_x86_64)"
t "$C/W-C0033-001?Authorization=$K&format=JSON" "Dalvik/2.1.0 (Linux; U; Android 16; sdk_gphone64_x86_64)"
t "$C/O-A0001-001?Authorization=$K&format=JSON&limit=1" "Dalvik/2.1.0 (Linux; U; Android 16; sdk_gphone64_x86_64)"
t "$C/F-D0047-089?Authorization=$K&format=JSON&limit=1" "Dalvik/2.1.0 (Linux; U; Android 16; sdk_gphone64_x86_64)"
cat index.txt
