#!/usr/bin/env python3
"""课表单格 OCR 二次校验（referee）

用途：把模块 B 的自训模型（主）与 PP-OCRv4（次）放在同一批格子上做交叉校验，
      输出每格的仲裁档位和三档统计。主模型不在场时，可以只跑次模型，产出基线 predictions。

用法：
  # 1) 只出次模型基线（给它真值可顺带算准确率）
  python3 referee.py --cells dir/ --truth truth.csv --emit secondary.csv

  # 2) 主模型在场时做仲裁
  python3 referee.py --cells dir/ --truth truth.csv --primary predictions.csv --out arbitrated.csv

predictions.csv 需要列：row,col,text,conf（conf 0~1）
仲裁.csv 额外列：second,second_conf,decision,agree

依赖：opencv-python、rapidocr-onnxruntime
"""
import argparse, csv, json, time
from pathlib import Path

import cv2
import numpy as np


def load_secondary():
    from rapidocr_onnxruntime.ch_ppocr_rec import TextRecognizer
    from rapidocr_onnxruntime.main import DEFAULT_CFG_PATH
    from rapidocr_onnxruntime.utils import read_yaml, update_model_path

    cfg = update_model_path(read_yaml(DEFAULT_CFG_PATH))
    return TextRecognizer(cfg["Rec"])


def run_secondary(rec, img_path):
    img = cv2.imread(str(img_path))
    if img is None:
        return "", 0.0
    out, _ = rec(img)
    if not out:
        return "", 0.0
    txt, conf = out[0][0], float(out[0][1])
    return txt.replace(" ", "").strip(), conf


def decide(p_text, p_conf, s_text, s_conf):
    """三档仲裁：绿=可直接用；黄=进待核但默认接受；红=必须人工看。"""
    agree = (p_text == s_text)
    if agree and p_conf >= 0.90:
        return "green", agree
    if agree and p_conf >= 0.60:
        return "yellow", agree
    if agree:
        return "red", agree
    # 不一致：谁更可信？两边都高就必然红；一高一低按低的降档
    if p_conf >= 0.90 and s_conf >= 0.90:
        return "red", agree
    if p_conf >= 0.90 or (s_conf >= 0.90 and p_text == ""):
        return "yellow", agree
    return "red", agree


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cells", required=True)
    ap.add_argument("--truth", default=None)
    ap.add_argument("--primary", default=None, help="主模型预测 csv；缺省只跑次模型")
    ap.add_argument("--emit", default=None, help="把次模型结果写成 csv")
    ap.add_argument("--out", default=None, help="仲裁结果 csv")
    a = ap.parse_args()

    cells = Path(a.cells)
    truth = {}
    if a.truth:
        for r in csv.DictReader(open(a.truth, encoding="utf-8")):
            truth[(int(r["row"]), int(r["col"]))] = r["text"].strip()

    primary = {}
    if a.primary:
        for r in csv.DictReader(open(a.primary, encoding="utf-8")):
            primary[(int(r["row"]), int(r["col"]))] = (r["text"].strip(), float(r.get("conf") or 0))

    rec = load_secondary()
    rows, t0 = [], time.time()
    for png in sorted(cells.glob("r*_c*.png")):
        stem = png.stem[1:]
        ri, ci = stem.split("_c")
        key = (int(ri), int(ci))
        s_text, s_conf = run_secondary(rec, png)
        p_text, p_conf = primary.get(key, ("", 0.0))
        item = {"row": key[0], "col": key[1], "second": s_text,
                "second_conf": round(s_conf, 4), "truth": truth.get(key, "")}
        if primary:
            d, agree = decide(p_text, p_conf, s_text, s_conf)
            item.update({"primary": p_text, "primary_conf": round(p_conf, 4),
                         "agree": int(agree), "decision": d})
        rows.append(item)

    ms = (time.time() - t0) * 1000 / max(len(rows), 1)

    # 统计
    rep = {"cells": len(rows), "ms_per_cell_secondary": round(ms, 1)}
    if truth:
        hit = sum(1 for r in rows if r["second"] == r["truth"])
        nb = [r for r in rows if r["truth"]]
        hit_nb = sum(1 for r in nb if r["second"] == r["truth"])
        rep["secondary_exact"] = round(hit / max(len(rows), 1), 4)
        rep["secondary_exact_nonblank"] = round(hit_nb / max(len(nb), 1), 4)
    if primary and truth:
        wrong = [r for r in rows if r["primary"] != r["truth"]]
        flagged = [r for r in wrong if r["decision"] in ("yellow", "red")]
        rep["primary_exact"] = round(sum(1 for r in rows if r["primary"] == r["truth"]) / max(len(rows), 1), 4)
        rep["wrong_cells"] = len(wrong)
        rep["wrong_flagged_recall"] = round(len(flagged) / max(len(wrong), 1), 4) if wrong else None
        rep["false_alarm"] = sum(1 for r in rows if r["primary"] == r["truth"] and r["decision"] != "green")
    print(json.dumps(rep, ensure_ascii=False, indent=1))

    if a.emit:
        cols = ["row", "col", "second", "second_conf"]
        with open(a.emit, "w", newline="", encoding="utf-8") as f:
            w = csv.DictWriter(f, fieldnames=cols, extrasaction="ignore")
            w.writeheader()
            w.writerows(rows)
        print("wrote", a.emit)
    if a.out:
        with open(a.out, "w", newline="", encoding="utf-8") as f:
            w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
            w.writeheader()
            w.writerows(rows)
        print("wrote", a.out)


if __name__ == "__main__":
    main()
