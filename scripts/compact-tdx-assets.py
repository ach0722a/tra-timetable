"""把 fetch-tdx-assets.ps1 抓下來的 TDX 原始回應精簡後寫入 app/src/main/assets/tdx/。

保留 TDX 原本的欄位名稱與結構（App 用同一套 TdxMapper 解析 API 回應與內建資料），只刪掉用不到的欄位
（地址、電話、日韓文站名、時刻表的站名等），並輸出為不含空白的 JSON。都是公開資料，不含金鑰。

用法：python scripts/compact-tdx-assets.py <原始資料夾> <輸出資料夾>
"""
import gzip
import json
import os
import re
import sys


def load(path):
    with open(path, "rb") as f:
        raw = f.read()
    if raw[:2] == b"\x1f\x8b":  # 伺服器回 gzip 而下載工具沒有自動解壓
        raw = gzip.decompress(raw)
    return json.loads(raw.decode("utf-8-sig"))


def name(n):
    n = n or {}
    out = {"Zh_tw": n.get("Zh_tw", "")}
    if n.get("En"):
        out["En"] = n["En"]
    return out


def dump(obj, path):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(obj, f, ensure_ascii=False, separators=(",", ":"))
    print(f"{os.path.basename(path)}: {os.path.getsize(path):,} bytes")


def main(src, out):
    os.makedirs(out, exist_ok=True)
    meta_path = os.path.join(out, "meta.json")
    meta = load(meta_path) if os.path.exists(meta_path) else {}
    has = lambda n: os.path.exists(os.path.join(src, n))

    if has("Station.json"):
        compact_stations(src, out, meta)
    if has("GeneralTrainTimetable.json"):
        compact_timetable(src, out, meta)
    if has("ODFare.json"):
        compact_fares(src, out, meta)
    dump(meta, meta_path)


def city_of(address):
    """「300003新竹市東區…」→「新竹市」。TDX Station 沒有縣市欄位，從地址開頭取。"""
    m = re.match(r"^\d*\s*(\S{2}[縣市])", address or "")
    return m.group(1) if m else ""


def compact_stations(src, out, meta):
    st = load(os.path.join(src, "Station.json"))
    meta["stationsUpdated"] = st.get("UpdateTime", "")
    stations = [
        {
            "StationID": s["StationID"],
            "StationName": name(s.get("StationName")),
            "LocationCity": city_of(s.get("StationAddress")),
            "StationPosition": {
                "PositionLat": (s.get("StationPosition") or {}).get("PositionLat"),
                "PositionLon": (s.get("StationPosition") or {}).get("PositionLon"),
            },
        }
        for s in st.get("Stations", [])
        if s.get("StationID")
    ]
    # 只更新車站時，沿用上一版內建資料的路線（Line、StationOfLine）
    prev_path = os.path.join(out, "stations.json")
    prev = load(prev_path) if os.path.exists(prev_path) else {}
    lines = load(os.path.join(src, "Line.json")) if os.path.exists(os.path.join(src, "Line.json")) else {"Lines": prev.get("Lines", [])}
    sol = (
        load(os.path.join(src, "StationOfLine.json"))
        if os.path.exists(os.path.join(src, "StationOfLine.json"))
        else {"StationOfLines": prev.get("StationOfLines", [])}
    )
    dump(
        {
            "UpdateTime": st.get("UpdateTime", ""),
            "Stations": stations,
            "Lines": [{"LineID": l["LineID"], "LineName": name(l.get("LineName"))} for l in lines.get("Lines", [])],
            "StationOfLines": [
                {"LineID": x["LineID"], "Stations": [{"Sequence": s.get("Sequence", 0), "StationID": s["StationID"]} for s in x.get("Stations", [])]}
                for x in sol.get("StationOfLines", [])
            ],
        },
        os.path.join(out, "stations.json"),
    )



def compact_timetable(src, out, meta):
    gt = load(os.path.join(src, "GeneralTrainTimetable.json"))
    days = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    trains = []
    for t in gt.get("TrainTimetables", []):
        info = t.get("TrainInfo", {})
        sd = t.get("ServiceDay") or {}
        trains.append(
            {
                "TrainInfo": {
                    "TrainNo": info.get("TrainNo", ""),
                    "Direction": info.get("Direction", 0),
                    **({"TrainTypeID": info["TrainTypeID"]} if info.get("TrainTypeID") else {}),
                    **({"TrainTypeCode": info["TrainTypeCode"]} if info.get("TrainTypeCode") else {}),
                    "TrainTypeName": {"Zh_tw": (info.get("TrainTypeName") or {}).get("Zh_tw", "")},
                    **({"Note": info["Note"]} if info.get("Note") else {}),
                },
                "StopTimes": [
                    {
                        "StopSequence": s.get("StopSequence", 0),
                        "StationID": s["StationID"],
                        **({"ArrivalTime": s["ArrivalTime"]} if s.get("ArrivalTime") else {}),
                        **({"DepartureTime": s["DepartureTime"]} if s.get("DepartureTime") else {}),
                    }
                    for s in t.get("StopTimes", [])
                ],
                "ServiceDay": {d: int(sd.get(d, 1)) for d in days},
            }
        )
    meta["timetableEffective"] = gt.get("EffectiveDate", "")
    meta["timetableExpire"] = gt.get("ExpireDate", "")
    dump(
        {
            "UpdateTime": gt.get("UpdateTime", ""),
            "EffectiveDate": gt.get("EffectiveDate", ""),
            "ExpireDate": gt.get("ExpireDate", ""),
            "TrainTimetables": trains,
        },
        os.path.join(out, "general_timetable.json"),
    )



def compact_fares(src, out, meta):
    # 全線票價表：ODFare 不支援 $top/$skip/$filter，一次回傳全部（約 100 萬筆）。
    # 每組起訖站只留自強／莒光／區間三種成人全票，規則與 App 的 TdxMapper.fares 相同。
    od = load(os.path.join(src, "ODFare.json"))
    table = fare_table(od.get("ODFares", []))
    meta["fareSrcVersion"] = od.get("SrcVersion", "")
    meta["fareEffective"] = od.get("EffectiveDate", "")
    meta["farePairs"] = len(table)
    by_origin = {}
    for (o, d), (e, c, l) in sorted(table.items()):
        by_origin.setdefault(o, []).append(f"{d}:{'' if e is None else e},{'' if c is None else c},{'' if l is None else l}")
    dump(
        {
            "SrcVersion": od.get("SrcVersion", ""),
            "EffectiveDate": od.get("EffectiveDate", ""),
            "Format": "Fares[origin] = 'dest:自強,莒光,區間;...'（空白表示無此車種票價）",
            "Fares": {o: ";".join(v) for o, v in by_origin.items()},
        },
        os.path.join(out, "fares.json"),
    )


FARE_CODES = [("E", [3, 1, 2, 11, 12]), ("C", [4]), ("L", [6, 10, 5])]


def fares_for(records):
    """與 TdxMapper.fares 相同：最短里程、成人（FareClass 1）標準座一般票，依車種代碼對應三種等級。"""
    dists = [r.get("TravelDistance") for r in records if r.get("TravelDistance") is not None]
    shortest = min(dists) if dists else None
    price_by_type = {}
    for r in records:
        dist = r.get("TravelDistance")
        if shortest is not None and dist is not None and dist > shortest + 0.01:
            continue
        fs = r.get("Fares", [])
        sel = [f for f in fs if f.get("FareClass") == 1 and f.get("CabinClass") == 1 and f.get("TicketType") == 1]
        if not sel:
            sel = [f for f in fs if f.get("FareClass") == 1]
        if not sel:
            continue
        price = int(min(f.get("Price", 0) for f in sel))
        if price > 0:
            price_by_type[r.get("TrainType")] = price
    if not price_by_type:
        return None
    by_code = {}
    for cls, codes in FARE_CODES:
        for c in codes:
            if c in price_by_type:
                by_code[cls] = price_by_type[c]
                break
    if by_code:
        return (by_code.get("E"), by_code.get("C"), by_code.get("L"))
    prices = sorted(set(price_by_type.values()), reverse=True)
    return (prices[0], prices[1] if len(prices) > 1 else prices[0], prices[-1])


def fare_table(records):
    grouped = {}
    for r in records:
        grouped.setdefault((r["OriginStationID"], r["DestinationStationID"]), []).append(r)
    out = {}
    for key, recs in grouped.items():
        f = fares_for(recs)
        if f:
            out[key] = f
    return out


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
