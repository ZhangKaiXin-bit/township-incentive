package app.bonus;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;

import static app.bonus.BonusProblem.check;
import static app.bonus.Performance.*;
import static java.math.BigDecimal.ZERO;

/**
 * 按单位和乡镇归并首张表的数据，服务层使用 PerformanceInput 统一校验和标准化。
 * POI 5.3.0 的 SXSSFWorkbook.close() 已调用 dispose()，导出由 try-with-resources 清理临时文件。
 */
final class PerformanceExcel {
    private PerformanceExcel() {}

    record Parsed<T>(Map<String, String> mapping, List<T> items) {}

    private static final int MAX_ROWS = 5000;
    private static final Pattern NUMBER = Pattern.compile("[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+");
    private static final Pattern FORMAT_LITERAL = Pattern.compile("\"[^\"]*\"|\\\\.");
    private static final String IDENTIFIERS = "期间 单位编码 单位名称 乡镇 ";

    private static String label(String text, boolean goals) {
        String name = text.toUpperCase(Locale.ROOT).replaceAll("[\\s　_：:%％]", "")
                .replaceAll("[（(][^）)]*[）)]", "");
        return switch (name) {
            case "月份", "期间", "年月", "账期", "考核月", "考核月份", "考核期间" -> "期间";
            case "编码", "单位编码", "单位代码", "机构编码", "分公司编码", "分公司代码" -> "单位编码";
            case "单位", "单位名称", "机构名称", "分公司", "分公司名称", "所属分公司" -> "单位名称";
            case "乡镇", "乡镇名", "乡镇名称", "所属乡镇", "乡镇网格" -> "乡镇";
            case "负责人", "负责人姓名", "乡镇负责人", "乡镇负责人姓名" -> "负责人";
            case "分公司分", "分公司得分", "分公司评分", "分公司上报分", "分公司考核分", "分公司打分", "分公司上报得分" -> "分公司分";
            case "指标", "指标名", "指标名称", "考核指标", "考核指标名称", "考核项目", "业务指标", "业务名称" -> "指标";
            case "目标", "目标值", "月目标", "月目标值", "考核目标", "目标量", "任务量" -> "目标值";
            case "工号", "办理工号", "办理人工号", "员工工号", "人员工号", "受理工号", "业务办理工号" -> "办理工号";
            case "人员类型", "人员类别", "员工类型", "直销类型" -> "人员类型";
            case "V网功能率", "V网功能开通率", "V网功能办理率" -> "V网功能率";
            case "整笔否决", "否决", "是否否决", "否决标志", "否决标记", "一票否决", "是否一票否决" -> "否决";
            default -> product(name, goals);
        };
    }

    private static String product(String name, boolean goals) {
        name = name.replaceFirst("^(?:月目标|目标值?|完成值?)", "")
                .replaceFirst("(?:月目标值?|目标值?|目标量|实际完成值?|完成值?|完成量|业务量|数量)$", "");
        name = switch (name) {
            case "高套" -> "高套餐";
            case "新增宽带", "宽带新增量", "宽带净新增", "宽带净增" -> "宽带新增";
            case "竣工", "竣工宽带", "宽带竣工量" -> "宽带竣工";
            case "续约", "续约宽带", "宽带续约量" -> "宽带续约";
            case "宽带" -> goals ? "宽带新增" : "宽带";
            case "升档" -> goals ? "线下升档" : "升档";
            case "高销宽带" -> "宽带";
            case "高销升档" -> "升档";
            case "泛屏合计" -> "泛屏";
            default -> name;
        };
        if (name.equals("宽带新增") || name.equals("泛屏")) return name;
        for (String key : goals ? METRICS : VOLUMES) {
            if (key.equalsIgnoreCase(name)) return key;
        }
        return "";
    }

    private record Fields(Row row, Map<String, Integer> columns) {
        String get(String field) {
            Integer index = columns.get(field);
            if (index == null) return "";
            Cell cell = row.getCell(index);
            if (cell == null || cell.getCellType() == CellType.BLANK) return "";
            if (cell.getCellType() == CellType.STRING) return cell.getStringCellValue().strip();
            // 文本工号和用 00000 等数字格式补零的工号都保留前导零。
            if ((field.equals("办理工号") || field.equals("单位编码")) && cell.getCellType() == CellType.NUMERIC
                    && cell.getCellStyle().getDataFormatString().matches("0{2,}")) {
                return new DataFormatter(Locale.ROOT).formatCellValue(cell);
            }
            return BonusExcel.value(row, index).strip();
        }

        String required(String field) {
            String value = get(field);
            check(!value.isEmpty(), "缺少" + field);
            return value;
        }

        BigDecimal number(String field) {
            String text = get(field);
            if (text.isEmpty()) return null;
            boolean rate = field.equals("V网功能率");
            if (rate) text = text.replaceFirst("[%％]$", "").strip();
            check(NUMBER.matcher(text).matches(), field + "须为非负数");
            BigDecimal value = new BigDecimal(text);
            if (rate) {
                // 只转换 Excel 百分比格式的数值。常规格式的 0.6 表示 0.6%，不能按大小猜测。
                Cell cell = row.getCell(columns.get(field));
                String format = cell.getCellStyle().getDataFormatString();
                if (cell.getCellType() == CellType.NUMERIC && format != null
                        && FORMAT_LITERAL.matcher(format).replaceAll("").contains("%")) {
                    value = value.movePointRight(2);
                }
                check(value.compareTo(BigDecimal.valueOf(100)) <= 0, "V网功能率须在 0 至 100 之间");
            }
            return value;
        }

        BigDecimal target(String field) {
            BigDecimal value = number(field);
            check(value != null, field + "不能为空");
            return value;
        }

        Key key(String period, List<Map<String, Object>> units) {
            String month = get("期间");
            check(month.isEmpty() || month.equals(period), "期间与所选月份不一致");
            String code = get("单位编码");
            String title = get("单位名称");
            check(!code.isEmpty() || !title.isEmpty(), "缺少单位编码或单位名称");
            for (var unit : units) {
                if ((code.isEmpty() || code.equals(unit.get("code")))
                        && (title.isEmpty() || title.equals(unit.get("title")))) {
                    return new Key((String) unit.get("code"), required("乡镇"));
                }
            }
            throw new BonusProblem(403, "单位编码与名称不符、未知或无权录入");
        }
    }

    private static void validateHeader(Set<String> names, boolean goals) {
        if (goals) {
            check(names.contains("负责人"), "缺少负责人列");
            if (names.contains("指标") || names.contains("目标值")) {
                check(names.contains("指标") && names.contains("目标值"), "长表须同时包含指标和目标值列");
                check(METRICS.stream().noneMatch(names::contains), "请勿混用目标长表和宽表");
            } else {
                for (String metric : METRICS) check(names.contains(metric), "缺少" + metric + "目标列");
            }
        } else {
            for (String field : List.of("办理工号", "人员类型", "V网功能率")) {
                check(names.contains(field), "缺少" + field + "列");
            }
            check(names.contains("宽带新增") || VOLUMES.stream().anyMatch(names::contains), "缺少业务量列");
        }
    }

    private static Map<String, Integer> header(Row row, boolean goals) {
        var columns = new LinkedHashMap<String, Integer>();
        var duplicates = new HashSet<String>();
        for (Cell cell : row) {
            String field = label(BonusExcel.value(row, cell.getColumnIndex()), goals);
            if (!field.isEmpty() && columns.put(field, cell.getColumnIndex()) != null) duplicates.add(field);
        }
        boolean unit = columns.containsKey("单位编码") || columns.containsKey("单位名称");
        if (!unit || !columns.containsKey("乡镇")) return Map.of();
        check(duplicates.isEmpty(), "重复表头：" + duplicates);
        validateHeader(columns.keySet(), goals);
        return columns;
    }

    private static boolean blank(Row row) {
        boolean empty = true;
        for (Cell cell : row) {
            // 扫描整行，包括不参与字段映射的附加列，避免漏掉公式和错误单元格。
            CellType type = cell.getCellType();
            check(type != CellType.FORMULA && type != CellType.ERROR,
                    "第 " + (row.getRowNum() + 1) + " 行不接受公式或错误单元格，请粘贴为值");
            if (type == CellType.BLANK || (type == CellType.STRING && cell.getStringCellValue().isBlank())) continue;
            empty = false;
        }
        return empty;
    }

    private static Map<String, String> read(MultipartFile file, String period, List<Map<String, Object>> units,
                                            boolean goals, BiConsumer<Key, Fields> accept) {
        check(file != null && !file.isEmpty() && file.getSize() <= 5 * 1024 * 1024,
                "请选择非空且不超过 5MB 的 Excel 文件");
        try (InputStream in = file.getInputStream(); Workbook book = WorkbookFactory.create(in)) {
            Sheet sheet = book.getSheetAt(0);
            check(sheet.getLastRowNum() < MAX_ROWS + 10, "最多支持 5000 条记录");
            var mapping = new LinkedHashMap<String, String>();
            Map<String, Integer> columns = Map.of();
            int count = 0;
            for (Row row : sheet) {
                if (columns.isEmpty()) {
                    if (row.getRowNum() >= 10) break;
                    columns = header(row, goals);
                    columns.forEach((field, index) -> mapping.put(BonusExcel.value(row, index), field));
                    continue;
                }
                if (blank(row)) continue;
                check(++count <= MAX_ROWS, "最多支持 5000 条记录");
                Fields fields = new Fields(row, columns);
                try {
                    accept.accept(fields.key(period, units), fields);
                } catch (BonusProblem ex) {
                    throw new BonusProblem(ex.status, "第 " + (row.getRowNum() + 1) + " 行：" + ex.getMessage());
                }
            }
            check(!columns.isEmpty(), "前十行未识别表头：请包含乡镇和单位编码或单位名称");
            check(count > 0, "请提供 1–5000 条数据");
            return mapping;
        } catch (BonusProblem ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BonusProblem(400, "无法读取 Excel，请检查文件是否损坏、加密或格式错误");
        }
    }

    private static BigDecimal merge(BigDecimal previous, BigDecimal next, String field) {
        if (next == null) return previous;
        check(previous == null || previous.compareTo(next) == 0, "同一乡镇的" + field + "不一致");
        return next;
    }

    static Parsed<Goal> goals(MultipartFile file, String period, List<Map<String, Object>> units) {
        var towns = new LinkedHashMap<Key, Goal>();
        var mapping = read(file, period, units, true, (key, row) -> {
            Goal old = towns.get(key);
            String manager = row.get("负责人");
            BigDecimal score = row.number("分公司分");
            if (old != null) {
                check(row.columns().containsKey("指标"), "重复乡镇：" + key.town());
                if (manager.isEmpty()) manager = old.manager();
                check(old.manager().isEmpty() || old.manager().equals(manager), "同一乡镇的负责人不一致");
                score = merge(old.branchScore(), score, "分公司分");
            }
            Map<String, BigDecimal> targets = old == null ? new LinkedHashMap<>() : old.targets();
            if (row.columns().containsKey("指标")) {
                String name = row.required("指标");
                String metric = label(name, true);
                check(METRICS.contains(metric), "未知指标：" + name);
                check(!targets.containsKey(metric), key.town() + "重复指标：" + metric);
                targets.put(metric, row.target("目标值"));
            } else {
                for (String metric : METRICS) targets.put(metric, row.target(metric));
            }
            towns.put(key, new Goal(key.unit(), key.town(), manager, targets, score));
        });
        for (Goal goal : towns.values()) {
            check(!goal.manager().isEmpty(), goal.town() + "缺少负责人");
            for (String metric : METRICS) {
                check(goal.targets().containsKey(metric), goal.town() + "缺少" + metric + "目标值");
            }
        }
        return new Parsed<>(mapping, List.copyOf(towns.values()));
    }

    private static final class TownFacts {
        BigDecimal rate;
        Boolean veto;
        final List<Employee> employees = new ArrayList<>();

        void add(Fields row, String id) {
            rate = merge(rate, row.number("V网功能率"), "V网功能率");
            String flag = row.get("否决");
            if (!flag.isEmpty()) {
                boolean value = switch (flag.toUpperCase(Locale.ROOT)) {
                    case "是", "1", "TRUE" -> true;
                    case "否", "0", "FALSE" -> false;
                    default -> throw new BonusProblem(400, "整笔否决只接受是/否、1/0 或 TRUE/FALSE");
                };
                check(veto == null || veto == value, "同一乡镇的整笔否决标志不一致");
                veto = value;
            }
            String kind = row.required("人员类型");
            check(KINDS.contains(kind), "人员类型须为原有直销、新招直销或其他");
            var volumes = new LinkedHashMap<String, BigDecimal>();
            for (String name : VOLUMES) {
                BigDecimal value = row.number(name);
                if (value != null) volumes.put(name, value);
            }
            BigDecimal net = row.number("宽带新增");
            if (net != null) {
                BigDecimal gross = net.add(volumes.getOrDefault("宽带续约", ZERO));
                check(!volumes.containsKey("宽带竣工") || gross.compareTo(volumes.get("宽带竣工")) == 0,
                        "宽带新增与竣工减续约不一致");
                volumes.put("宽带竣工", gross);
            }
            BigDecimal screens = row.number("泛屏");
            if (screens != null) {
                BigDecimal sum = volumes.getOrDefault("云电脑", ZERO).add(volumes.getOrDefault("灵犀屏", ZERO))
                        .add(volumes.getOrDefault("投影仪", ZERO));
                check(screens.compareTo(sum) == 0, "泛屏须等于云电脑、灵犀屏和投影仪三项之和，请填写分项");
            }
            check(!volumes.isEmpty(), "请填写业务量，无销量请填 0");
            employees.add(new Employee(id, kind, volumes));
        }
    }

    static Parsed<Facts> facts(MultipartFile file, String period, List<Map<String, Object>> units) {
        var towns = new LinkedHashMap<Key, TownFacts>();
        var ids = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        var mapping = read(file, period, units, false, (key, row) -> {
            String id = row.required("办理工号");
            check(ids.add(id), "当月办理工号重复：" + id);
            towns.computeIfAbsent(key, k -> new TownFacts()).add(row, id);
        });
        var items = new ArrayList<Facts>();
        towns.forEach((key, town) -> {
            check(town.rate != null, key.town() + "缺少V网功能率");
            items.add(new Facts(key.unit(), key.town(), town.rate, Boolean.TRUE.equals(town.veto), town.employees));
        });
        return new Parsed<>(mapping, items);
    }

    static byte[] sample(String type, String period, List<Map<String, Object>> units, List<Goal> saved)
            throws IOException {
        check("goals".equals(type) || "facts".equals(type), "未知样例类型");
        var titles = new LinkedHashMap<String, String>();
        for (var unit : units) titles.put((String) unit.get("code"), (String) unit.get("title"));
        var towns = new ArrayList<Key>();
        if (type.equals("facts") && !saved.isEmpty()) {
            for (Goal goal : saved) {
                if (titles.containsKey(goal.unit())) towns.add(goal.key());
            }
        } else {
            titles.forEach((code, title) -> towns.add(new Key(code, title.replaceFirst("分公司$", "") + "镇")));
        }
        try (Workbook book = new SXSSFWorkbook()) {
            if (type.equals("goals")) {
                Sheet sheet = sheet(book, "乡镇目标", IDENTIFIERS + "负责人 "
                        + String.join("目标 ", METRICS) + "目标 分公司分");
                for (Key key : towns) {
                    Row row = row(sheet, period, key.unit(), titles.get(key.unit()), key.town(), "示例负责人");
                    for (String metric : METRICS) append(row, 10);
                    append(row, 30);
                }
            } else {
                sampleFacts(book, period, titles, towns);
            }
            return bytes(book);
        }
    }

    private static void sampleFacts(Workbook book, String period, Map<String, String> titles, List<Key> towns) {
        Sheet sheet = sheet(book, "完成值", IDENTIFIERS + "办理工号 人员类型 V网功能率(%) 整笔否决 " + String.join(" ", VOLUMES));
        var sequence = new LinkedHashMap<String, Integer>();
        // 通常每镇演示两人，乡镇较多时每镇一行，保持每镇八项合计均为 10。
        int people = towns.size() <= MAX_ROWS / 2 ? 2 : 1;
        for (Key key : towns) {
            String code = key.unit();
            String prefix = code + "-" + sequence.merge(code, 1, Integer::sum) + "-";
            boolean recruit = code.equals("A02");
            for (int i = 1; i <= people; i++) {
                Row row = row(sheet, period, code, titles.get(code), key.town(), prefix + i,
                        recruit ? "新招直销" : "原有直销", recruit ? 59 : 60, yesNo(code.equals("A03")));
                for (String product : VOLUMES) {
                    Integer volume = switch (product) {
                        case "高套餐", "FTTR", "新业务", "权益", "线下升档", "V网" -> 10 / people;
                        case "宽带竣工" -> 12 / people;
                        case "宽带续约", "投影仪" -> 2 / people;
                        case "云电脑", "灵犀屏" -> 4 / people;
                        default -> null;
                    };
                    append(row, volume);
                }
            }
        }
    }

    static byte[] results(Overview overview) throws IOException {
        try (Workbook book = new SXSSFWorkbook()) {
            Sheet summary = sheet(book, "测算汇总", IDENTIFIERS + "负责人 状态 统一得分 分公司分 总分 计提金额 规则版本 批次 "
                    + "V网功能率(%) 整笔否决 判定 原有直销人数 新招有销人数 高销人数 微格直销得分 微格说明 "
                    + String.join("得分 ", METRICS) + "得分");
            Sheet metrics = sheet(book, "指标明细", IDENTIFIERS + "指标 目标值 完成值 完成率(%) 满分 得分 计分说明 规则版本 批次");
            Sheet sales = sheet(book, "个人高销明细", IDENTIFIERS + "办理工号 人员类型 加权销量 是否有销 是否高销 规则版本 批次 "
                    + String.join(" ", VOLUMES));
            for (Entry entry : overview.entries()) {
                Goal goal = entry.goal();
                Facts facts = entry.facts();
                Result result = entry.result();
                Row line = row(summary, overview.period(), goal.unit(), entry.title(), goal.town(), goal.manager(),
                        entry.status(), result == null ? null : result.uniformScore(), goal.branchScore(),
                        result == null ? null : result.totalScore(), result == null ? null : result.payout(),
                        result == null ? null : result.version(), entry.batch(), facts == null ? null : facts.vRate(),
                        facts == null ? null : yesNo(facts.veto()));
                if (result == null) continue;
                Breakdown detail = result.breakdown();
                append(line, detail.reason(), detail.existing(), detail.recruited(), detail.highSellers(),
                        detail.teamScore(), detail.teamNote());
                var scores = new LinkedHashMap<String, BigDecimal>();
                for (Metric item : detail.items()) {
                    scores.put(item.name(), item.score());
                    row(metrics, overview.period(), goal.unit(), entry.title(), goal.town(), item.name(), item.target(),
                            item.actual(), item.rate(), item.max(), item.score(), item.note(), result.version(), entry.batch());
                }
                for (String metric : METRICS) append(line, scores.get(metric));
                var workers = new LinkedHashMap<String, Map<String, BigDecimal>>();
                if (facts != null) {
                    for (Employee person : facts.employees()) workers.put(person.id(), person.volumes());
                }
                for (Sales person : detail.sales()) {
                    Row worker = row(sales, overview.period(), goal.unit(), entry.title(), goal.town(), person.id(),
                            person.kind(), person.weighted(), yesNo(person.sold()), yesNo(person.high()),
                            result.version(), entry.batch());
                    var volumes = workers.getOrDefault(person.id(), Map.of());
                    for (String name : VOLUMES) append(worker, volumes.getOrDefault(name, ZERO));
                }
            }
            return bytes(book);
        }
    }

    private static String yesNo(boolean flag) {
        return flag ? "是" : "否";
    }

    private static Sheet sheet(Workbook book, String name, String headers) {
        Sheet sheet = book.createSheet(name);
        sheet.createFreezePane(4, 1);
        CellStyle style = book.createCellStyle();
        style.setFillForegroundColor(IndexedColors.TEAL.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        Font font = book.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        style.setFont(font);
        CellStyle text = book.createCellStyle();
        text.setDataFormat(book.createDataFormat().getFormat("@"));
        Row header = row(sheet, (Object[]) headers.split(" "));
        for (Cell cell : header) {
            cell.setCellStyle(style);
            String field = cell.getStringCellValue();
            if (field.equals("期间") || field.equals("单位编码") || field.equals("办理工号")) {
                sheet.setDefaultColumnStyle(cell.getColumnIndex(), text);
            }
            int width = switch (field) {
                case "批次" -> 40;
                case "单位名称", "乡镇", "办理工号", "微格说明", "计分说明" -> 24;
                default -> 16;
            };
            sheet.setColumnWidth(cell.getColumnIndex(), width * 256);
        }
        return sheet;
    }

    private static Row row(Sheet sheet, Object... values) {
        Row row = sheet.createRow(sheet.getPhysicalNumberOfRows());
        append(row, values);
        return row;
    }

    private static void append(Row row, Object... values) {
        for (Object value : values) {
            Cell cell = row.createCell(row.getPhysicalNumberOfCells());
            if (value instanceof Number number) cell.setCellValue(number.doubleValue());
            else if (value != null) cell.setCellValue(value.toString());
        }
    }

    private static byte[] bytes(Workbook book) throws IOException {
        var out = new ByteArrayOutputStream();
        book.write(out);
        return out.toByteArray();
    }
}
