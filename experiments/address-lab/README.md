# 取件地址分支实验

目录外的正式应用保持原样。基础引擎固定为 04a9b0d，实验 APK 只包含原有的识别相关源码和此目录的 Kotlin 文件，包名 com.pickupcode.app.addresslab。构建时移除 INTERNET 权限和备份能力。无需云端 AI，不经过数据库、通知或无障碍服务。

## 复测

使用 Windows PowerShell 7、JBR、项目的 Android SDK 环境、Gradle 离线缓存和 Python 3。准备一个仓库外的全新私有目录。将前次冻结的 index.json、truth.txt、sites.txt 和 freeze.txt 放入其中，保持原字节及换行不变。禁止提交图片、日志和明文预测。将下方三个变量分别设为仓库、原图和本地 JUnit Platform Console Standalone 1.10.2 的绝对路径。

~~~powershell
$lab = Join-Path $repo 'experiments/address-lab'
& "$lab/build.ps1" -Repo $repo -Jdk 'D:/Android Studio/jbr'
& "$lab/regression.ps1" -Repo $repo -Runner $runner -Jdk 'D:/Android Studio/jbr'
py -X utf8 "$lab/run.py" $images
py -X utf8 "$lab/compare.py"
~~~

第一步跑 8 个独立规则测试并打包。可选第二步会修改临时构建目录以运行已有的 36 项相关测试及新增测试，保留正式项目的构建配置。下次构建请用新目录。

第三步要求一台已解锁的授权调试手机，会覆盖同包名实验程序，逐张传输并校验哈希。结束后仅对独立实验包执行 pm clear，保留实验包。原图须是本批无需 EXIF 旋转的竖屏截图。该测试程序对输入尺寸未做通用内存保护，勿用于任意大图。调试日志、raw.jsonl 和所有标注文件只供本机审核。

第四步核验冻结文件，离线读取预测。输出 summary.csv、targets.csv 和 timing.csv。只计 73 个主目标。站点命中包含完整命中。错码计漏码，有码但无地址计空址。非空未匹配可能是明确错选，也可能是部分地名或 OCR 错字。该脚本不复用旧实验的人工错选分类。

## 对照条件

1. 原版使用分享入口阈值 0.5，按码与类型去重，局部优先，多码禁止全屏兜底。预存、学习历史及 AI 为空。
2. 评分拼接在同一次 OCR 上按单码全图或多码卡片收集原结果、地址行与相邻行组合。拒绝明显收件地址、商品、码值等干扰，按站点、方向、柜号、距离等加分。低证据候选可留空。
3. 评分拼接及高清在非券图中检测到取件线索或快递候选时，按所有线索的纵向范围上下扩展原图宽的 48%，横向保留全宽。没有线索坐标时使用整图。重新运行 ML Kit、码提取与评分。高清快递候选数至少一个且不低于首轮才整组采用。候选数不等于正确数，仍须检查回退与误报。

三个条件共享低分辨率处理，时钟由 elapsedRealtimeNanos 提供。总计为原版、打分和高清增量之和，不含传输及持久化。高清策略可能替换正确结果，先在开发集观察，不适合据此直接合并上线。实验计时只在同一轮内比较。
