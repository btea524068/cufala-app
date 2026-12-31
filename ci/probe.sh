#!/bin/bash
# Where can the test machine read REAL road data without a TDX key? (高公局、公路局、警廣 open data)
mkdir -p probe_out; cd probe_out
try() { code=$(curl -s -L -m 60 -o "$1" -w "%{http_code} %{content_type}" --compressed "$2"); echo "$1 <- $2 -> $code $(stat -c %s "$1" 2>/dev/null)" | tee -a index.txt; head -c 2500 "$1" > "$1.head"; }
H=https://tisvcloud.freeway.gov.tw/history/motc20
try f_section.xml $H/Section.xml
try f_shape.xml $H/SectionShape.xml
try f_live.xml $H/LiveTraffic.xml
try f_link.xml $H/SectionLink.xml
try f_news.xml $H/News.xml
try f_cms.xml $H/CMS.xml
try f_root.html $H/
try f_incident.xml https://tisvcloud.freeway.gov.tw/history/motc20/LiveEvent.xml
try f_hist.html https://tisvcloud.freeway.gov.tw/history/
T=https://thbapp.thb.gov.tw/opendata
try h_root.html $T/
try h_section.xml $T/section/info/SectionInfo.xml
try h_shape.xml $T/section/shape/SectionShape.xml
try h_live.xml $T/section/livetrafficdata/LiveTrafficList.xml
try h_shape2.xml https://thbapp.thb.gov.tw/opendata/section1/SectionShape.xml
try pbs.json "https://od.moi.gov.tw/MOI/v1/pbs"
try pbs2.json "https://data.moi.gov.tw/MoiOD/System/DownloadFile.aspx?DATA=36384FA8-FACF-432E-BB5B-5F015E7BC1BE"
try dg.json "https://data.gov.tw/api/v2/rest/dataset/?q=%E5%8D%B3%E6%99%82%E8%B7%AF%E6%B3%81%E4%BA%8B%E4%BB%B6&limit=20"
try dg2.json "https://data.gov.tw/api/v2/rest/dataset/?q=SectionShape&limit=20"
ls -la
