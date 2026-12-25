# 乡镇负责人计提测算系统 · township-incentive

独立运行的 Java 17 / Spring Boot 3.3.5 应用。支持分公司目标填报、市公司完成值导入、版本化阶梯规则、重算、结果导出与审计。仅监听本机。

## Windows 评审版

1. 在 Windows 10/11 x64（.NET Framework 4.8）下完整解压运行包。已附 Java 运行时，另需本机 MySQL 8。
2. 在 MySQL 客户端按 UTF-8 执行 `init-mysql.sql`，或从解压目录的 CMD 运行 `mysql -h 127.0.0.1 -P 3306 -u root -p --default-character-set=utf8mb4 < init-mysql.sql`。创建 `township_incentive` 库、8 张表、3 家示例分公司与默认规则。重复执行不清空已有数据。应用账号由系统首次启动时创建。
3. 评审包的 `application.properties` 指向 `127.0.0.1:3306/township_incentive`，本机账号或密码不同时请修改该文件，不要公开它。双击 `township-incentive.exe`，系统自动选择网页端口并打开浏览器；关闭启动器即停止服务。若启动失败，执行 `debug.cmd` 查看错误。

## 源码启动与打包

安装 JDK 17、Maven 3.9。在项目目录运行 `mvn clean package`，开发模式运行 `java -jar target/township-incentive.jar`，默认 H2 文件库，访问 http://127.0.0.1:8097/ 。MySQL 模式先执行初始化 SQL，设置终端环境变量 `DB_USER`（默认 root）、`DB_PASSWORD`，再运行 `java -jar target/township-incentive.jar --spring.profiles.active=mysql`。可用 `SPRING_DATASOURCE_URL` 替换 JDBC URL。

Windows 下将 JDK 的 bin 加入 PATH 后运行 `package.cmd`，生成 `dist/`。自行构建的包默认使用 H2。如需 MySQL，在 dist 下创建 `application.properties`，设置 `spring.profiles.active=mysql`、`spring.datasource.username`、`spring.datasource.password`。请勿提交本地数据库配置、日志或业务数据。

`feature/bonus` 为业务开发分支，`main` 为集成版本。用 `git log --graph --oneline --all` 查看记录。

## 演示身份与合成样例

初始密码均为 `Demo@2026`。仅供本地演示；正式使用前通过账号权限重置所有演示密码、禁用不用的账号，并移除前端演示填充。登录状态仅存当前页面，刷新需重新登录，服务端令牌 8 小时到期，修改账号会注销该账号。

|账号|权限|单位|目标|完成|否决|默认计提（元）|
|---|---|---|---:|---:|---|---:|
|north|本单位目标录入与查询|A01 江北分公司|10000|11200|否|3900|
|south|本单位目标录入与查询|A02 南湖分公司|10000|8600|否|3000|
|hill|本单位目标录入与查询|A03 青山分公司|10000|6900|是|0|
|city|全市完成值导入、重算和查询|全市|||||
|admin|规则、账号权限、重算与日志|全市|||||

1. 依次用三个分公司账号在同一期间的“数据录入”下载各自的合成 Excel，拖回页面，校验后确认上传；也可手填 10000。未录完成时只保存目标。
2. 用 city 在“数据录入”下载三行完成值样例，拖入并确认。可按实际有目标的单位删减样例行。首张表前十行识别表头，编码/名称至少一列，必填目标值或完成值；期间可省略，否决可省略（默认否）。支持 .xls / .xlsx，最大 5 MB，不接受公式。金额非负，最多 14 位整数和两位小数，目标须大于零。拒绝同表重复单位、期间不符、越权、缺目标、整批无变化；有变化按期间及单位覆盖，整批事务提交并自动测算。
3. 默认 80%、100% 两档阈值，下界含等号；低中高系数 0.5 / 1 / 1.3，基数 3000，保底 1200，封顶 4800，启用否决时否决优先归零。按未舍入完成率判阶，金额四舍五入至分。上述合成数据合计 6900 元。结果页可导出。
4. admin 新增版本：选择当月为生效首月，阈值 90 / 100，系数 0.1 / 1 / 2，基数 3000，保底 1000，封顶 4000，启用否决。保存后到结果页重算当月，预期 4000 / 1000 / 0。生效区间含首尾，重叠选生效首月最晚者，同首月只能编辑。规则保存不自动覆盖历史，需逐月重算；结果表存每单位每月最新快照，批次与日志保留操作记录。

## HTTP API

前缀 `/api/bonus`。除登录外请求头 `X-Bonus: <token>`；JSON 请求使用 `Content-Type: application/json`。未指定 `period` 时取服务端当前月，格式 `YYYY-MM`。业务错误 400、登录失效 401、越权 403，返回 `message`。

|方法及路径|参数与说明|
|---|---|
|POST `/login`|`{"login":"north","password":"Demo@2026"}`，返回 token、user、period|
|POST `/logout`|注销当前令牌|
|GET `/data/{type}?period=2026-12`|units 基础单位、goals 目标、facts 完成、rules 规则、results 结果；batches 当期批次（市/系统）；accounts 权限、logs 最近 500 条日志（系统）。分公司仅查看本单位业务数据|
|POST `/goal`|分公司 `{"period":"2026-12","amount":"10000"}`，可选 code 只能是所属单位|
|POST `/import/{type}?period=2026-12&preview=true`|multipart 字段 file；goals 分公司，facts 市管理员。预览返回 mapping、items。不传 preview 或传 false 时重新校验、入库并测算，返回 batch、message|
|GET `/excel/{type}?period=2026-12`|goals / facts 生成所辖单位合成样例，results 导出所辖结果，返回 XLSX|
|POST `/recalculate?period=2026-12`|市或系统管理员重算当月已有完成值的单位|
|POST `/rule`|系统管理员，新增省略 ver，编辑传原 ver。示例见下|
|POST `/account`|系统管理员新增或修改 `{"login":"test01","kind":"BRANCH","unit_code":"A01","enabled":1,"password":"Example@123"}`。角色 BRANCH/CITY/ADMIN，账号 2–32 位小写字母数字下划线，新密码 8–128 位，编辑留空则保留|

规则请求示例：

```json
{"since_month":"2026-12","until_month":"9999-12","base_amt":3000,"low_pct":90,"high_pct":100,"low_mult":0.1,"mid_mult":1,"high_mult":2,"min_amt":1000,"max_amt":4000,"veto_on":1}
```
