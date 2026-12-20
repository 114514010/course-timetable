# 版式还原回归测试

`sample-ocr.json` 是一张真实课表照片（1920×1440）经 OCR 得到的带坐标文字行，共 80 行，含下方压着的另一张「中午及日间保洁」表格作为噪音。

> 样例已脱敏：学校名、班级号、学生姓名全部替换为占位符，坐标与版式保留原样。

`OcrParser` 不依赖 Android，可以直接在电脑上跑：

```bash
cd tools/parser-test
curl -sSLo json.jar https://repo1.maven.org/maven2/org/json/json/20231013/json-20231013.jar
javac -encoding UTF-8 -cp json.jar -d . ../../app/src/main/java/org/wyx/kcb/OcrParser.java Dump.java
java -cp .:json.jar Dump sample-ocr.json
```

期望输出：`7 个节次 · 35 个格子`，7 行 × 5 列全对；噪音表格不出现在结果里。

当前解析策略（2.1.1 起）：

- 不依赖「一/二/三」行标签——OCR 经常漏掉单个汉字，标签只用来定位标签列，行按纵向聚类顺序编号。
- 用表头（星期一…）估列心距，按列心距 1.05 倍做横向窗口，把表格外的东西（班号、下方另一张纸）先剔掉。
- 行距放宽到 3.2 倍行高，允许表内空行（午休、大课间）。
- 没有标签且右边格数少于 3 的行视为碎字跳过，连续 4 行才判定表格结束。
- 相邻两格被 OCR 粘成一串时（如「综合实践活动体育与健康」），按常见科目词表对半拆。
