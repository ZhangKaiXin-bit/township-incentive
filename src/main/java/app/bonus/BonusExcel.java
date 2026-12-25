package app.bonus;

import java.io.*;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;
import static app.bonus.BonusProblem.check;
import static app.bonus.LegacyBonusService.*;

final class BonusExcel {
    record Parsed(Map<String,String> mapping,List<Item> items){}
    static String label(String text){return switch(text.replaceAll("[\\s_（）()元]","")){
        case "机构编码","单位编码","分公司编码","单位代码","编码"->"编码";
        case "单位","单位名称","机构名称","分公司名称","分公司","乡镇"->"单位";
        case "期间","月份","考核期间","年月"->"期间";
        case "目标","目标值","月目标","目标金额"->"目标";
        case "完成","完成值","实际完成","实际完成值","完成金额"->"完成";
        case "否决","否决标志","是否否决","一票否决"->"否决";
        default->"";};}
    static String value(Row row,Integer n){
        Cell c=n==null?null:row.getCell(n);if(c==null)return "";
        check(c.getCellType()!=CellType.FORMULA&&c.getCellType()!=CellType.ERROR,"第 "+(row.getRowNum()+1)+" 行不接受公式或错误单元格，请粘贴为值");
        if(c.getCellType()==CellType.NUMERIC){if(DateUtil.isCellDateFormatted(c))return java.time.YearMonth.from(c.getLocalDateTimeCellValue()).toString();return java.math.BigDecimal.valueOf(c.getNumericCellValue()).stripTrailingZeros().toPlainString();}
        return new DataFormatter().formatCellValue(c).trim();
    }
    static Parsed parse(MultipartFile f,String type,String p,List<Map<String,Object>> units){
        check(!f.isEmpty()&&f.getSize()<=5242880,"请选择非空且不超过 5MB 的 Excel 文件");
        try(InputStream in=f.getInputStream(); Workbook w=WorkbookFactory.create(in)){
            Sheet s=w.getSheetAt(0);check(s.getLastRowNum()<=5010,"最多支持 5000 条记录");
            String key=type.equals("goals")?"目标":"完成";Map<String,Integer> index=new HashMap<>();Map<String,String> mapping=new LinkedHashMap<>();List<Item> items=new ArrayList<>();
            for(Row row:s){
                if(index.isEmpty()){
                    if(row.getRowNum()>=10)break;
                    Map<String,Integer> tmp=new HashMap<>();Set<String> duplicate=new HashSet<>();
                    for(Cell c:row){String k=label(value(row,c.getColumnIndex()));if(!k.isEmpty()&&tmp.put(k,c.getColumnIndex())!=null)duplicate.add(k);}
                    if(!tmp.containsKey(key)||(!tmp.containsKey("单位")&&!tmp.containsKey("编码")))continue;
                    check(duplicate.isEmpty(),"重复表头："+duplicate);index.putAll(tmp);index.forEach((k,v)->mapping.put(value(row,v),k));continue;
                }
                String code=value(row,index.get("编码")),title=value(row,index.get("单位")),amount=value(row,index.get(key)),period=value(row,index.get("期间")),flag=value(row,index.get("否决"));
                if((code+title+amount+period+flag).isEmpty())continue;
                String prefix="第 "+(row.getRowNum()+1)+" 行：";check(!code.isEmpty()||!title.isEmpty(),prefix+"缺少单位");
                var found=units.stream().filter(u->(code.isEmpty()||code.equals(u.get("code")))&&(title.isEmpty()||title.equals(u.get("title")))).findFirst();
                if(found.isEmpty())throw new BonusProblem(403,prefix+"单位编码与名称不符、未知或无权录入");
                check(period.isEmpty()||period.equals(p),prefix+"期间与所选月份不一致");
                int veto=switch(flag){case "","0","否"->0;case "1","是"->1;default->throw new BonusProblem(400,prefix+"否决只接受是/否或 1/0");};
                items.add(new Item((String)found.get().get("code"),number(amount,prefix+key),type.equals("goals")?0:veto));
            }
            check(!index.isEmpty(),"前十行未识别表头：必须含单位编码或单位名称，以及"+key+"值");check(!items.isEmpty()&&items.size()<=5000,"请提供 1–5000 条数据");return new Parsed(mapping,items);
        } catch (BonusProblem problem) {
            throw problem;
        } catch (Exception ex) {
            throw new BonusProblem(400, "无法读取 Excel，请检查文件是否损坏、加密或格式错误");
        }
    }
    static byte[] write(String type,String p,List<Map<String,Object>> list)throws IOException{
        try(Workbook w=new XSSFWorkbook();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            Sheet s=w.createSheet("计提"+p);s.createFreezePane(0,1);boolean results=type.equals("results"),goals=type.equals("goals");
            String[] headers=(results?"期间 单位编码 单位名称 目标值 完成值 否决 完成率(%) 系数 计提金额 规则版本 判定 批次":goals?"期间 单位编码 单位名称 目标值":"期间 单位编码 单位名称 完成值 否决").split(" ");
            String[] keys="period_key unit_code title goal_amt actual_amt veto_flag rate_pct factor payout ver reason batch_id".split(" ");
            CellStyle style=w.createCellStyle();style.setFillForegroundColor(IndexedColors.TEAL.getIndex());style.setFillPattern(FillPatternType.SOLID_FOREGROUND);Font font=w.createFont();font.setBold(true);font.setColor(IndexedColors.WHITE.getIndex());style.setFont(font);
            Row h=s.createRow(0);for(int j=0;j<headers.length;j++){Cell c=h.createCell(j);c.setCellValue(headers[j]);c.setCellStyle(style);s.setColumnWidth(j,j==11?11000:5200);}
            int n=0;for(var m:list){Row row=s.createRow(++n);Object[] demo={p,m.get("code"),m.get("title"),goals?10000:List.of(11200,8600,6900).get((n-1)%3),n==3?"是":"否"};
                for(int j=0;j<headers.length;j++){Object val=results?m.get(keys[j]):demo[j];Cell c=row.createCell(j);if(val instanceof Number x)c.setCellValue(x.doubleValue());else c.setCellValue(String.valueOf(val));}}
            w.write(out);return out.toByteArray();
        }
    }
}
