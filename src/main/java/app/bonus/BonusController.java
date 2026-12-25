package app.bonus;

import java.math.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.boot.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/bonus")
public class BonusController implements ApplicationRunner {
    private final JdbcTemplate db;
    private record Ticket(String login, Instant expiry) {}
    private final Map<String,Ticket> sessions = new ConcurrentHashMap<>();
    public BonusController(JdbcTemplate db){this.db=db;}
    @Override public void run(ApplicationArguments args){
        for(String[] a:new String[][]{{"admin","ADMIN",null},{"city","CITY",null},{"north","BRANCH","A01"},{"south","BRANCH","A02"},{"hill","BRANCH","A03"}}){
            if(db.queryForObject("select count(*) from bn_account where login=?",Integer.class,a[0])==0)
                db.update("insert into bn_account values(?,?,?,?,1)",a[0],hash("Demo@2026",UUID.randomUUID().toString()),a[1],a[2]);
        }
    }
    static String hash(String pass,String salt){
        try{return salt+":"+Base64.getEncoder().encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pass.toCharArray(),salt.getBytes(java.nio.charset.StandardCharsets.UTF_8),120000,256)).getEncoded());}
        catch(GeneralSecurityException ex){throw new IllegalStateException(ex);}
    }
    static class Problem extends RuntimeException {final int status; Problem(int s,String m){super(m);status=s;}}
    static void check(boolean ok,String m){if(!ok)throw new Problem(400,m);}
    @ExceptionHandler(Problem.class) ResponseEntity<?> error(Problem e){return ResponseEntity.status(e.status).body(Map.of("message",e.getMessage()));}
    List<Map<String,Object>> rows(String sql,Object...args){
        return db.query(sql,(r,i)->{Map<String,Object> m=new LinkedHashMap<>();var md=r.getMetaData();for(int c=1;c<=md.getColumnCount();c++)m.put(md.getColumnLabel(c).toLowerCase(Locale.ROOT),r.getObject(c));return m;},args);
    }
    void log(String who,String event,String detail){db.update("insert into bn_audit(actor,event_name,detail) values(?,?,?)",who,event,detail);}
    record User(String login,String kind,String unit){}
    User auth(String token,String...roles){
        Ticket t=sessions.get(token);
        if(t==null||!t.expiry.isAfter(Instant.now()))throw new Problem(401,"请重新登录");
        var list=rows("select login,kind,unit_code from bn_account where login=? and enabled=1",t.login);
        if(list.isEmpty())throw new Problem(401,"账号已停用");
        var a=list.get(0);User u=new User(t.login,(String)a.get("kind"),(String)a.get("unit_code"));
        if(roles.length>0&&!Arrays.asList(roles).contains(u.kind))throw new Problem(403,"当前角色没有此权限");return u;
    }
    @PostMapping("/login") public Object login(@RequestBody Map<String,String> body){
        var list=rows("select * from bn_account where login=? and enabled=1",body.get("login"));
        if(!list.isEmpty()){
            var a=list.get(0);String h=(String)a.get("digest");
            if(h.equals(hash(Objects.toString(body.get("password"),""),h.split(":")[0]))){
                String token=UUID.randomUUID().toString();String name=(String)a.get("login");
                sessions.values().removeIf(t->t.expiry.isBefore(Instant.now()));sessions.put(token,new Ticket(name,Instant.now().plusSeconds(28800)));
                log(name,"登录","成功");return Map.of("token",token,"user",auth(token),"period",YearMonth.now().toString());
            }
        }throw new Problem(401,"账号、密码错误或账号停用");
    }
    @PostMapping("/logout") public void logout(@RequestHeader("X-Bonus") String token){sessions.remove(token);}
    static String month(String s){if(s==null||s.isBlank())return YearMonth.now().toString();check(s.matches("[1-9]\\d{3}-(0[1-9]|1[012])"),"期间应为 YYYY-MM");return s;}
    void lock(){db.queryForList("select code from bn_unit where code='A01' for update");}
    List<Map<String,Object>> units(User u){return u.kind.equals("BRANCH")?rows("select * from bn_unit where code=?",u.unit):rows("select * from bn_unit order by code");}
    List<Map<String,Object>> data(User u,String type,String p){
        String table=switch(type){case "goals"->"bn_goal";case "facts"->"bn_fact";case "results"->"bn_result";default->throw new Problem(404,"未知数据集");};
        String q="select d.*,u.title from "+table+" d join bn_unit u on d.unit_code=u.code where d.period_key=?";
        return u.kind.equals("BRANCH")?rows(q+" and d.unit_code=?",p,u.unit):rows(q+" order by d.unit_code",p);
    }
    @GetMapping("/data/{type}") public Object query(@RequestHeader("X-Bonus") String token,@PathVariable String type,@RequestParam(required=false) String period){
        User u=auth(token);String p=month(period);
        return switch(type){
            case "units"->units(u);
            case "rules"->rows("select * from bn_policy order by since_month desc");
            case "accounts"->{auth(token,"ADMIN");yield rows("select login,kind,unit_code,enabled from bn_account order by login");}
            case "logs"->{auth(token,"ADMIN");yield rows("select * from bn_audit order by id desc limit 500");}
            case "batches"->{auth(token,"CITY","ADMIN");yield rows("select * from bn_batch where period_key=? order by created_at desc",p);}
            default->data(u,type,p);
        };
    }
    @Transactional @PostMapping("/account") public void account(@RequestHeader("X-Bonus") String token,@RequestBody Map<String,String> a){
        lock();User u=auth(token,"ADMIN");String login=a.getOrDefault("login",""),kind=a.get("kind"),unit="BRANCH".equals(kind)?a.get("unit_code"):null;
        check(login.matches("[a-z0-9_]{2,32}")&&Arrays.asList("BRANCH","ADMIN","CITY").contains(kind),"请检查账号和角色");
        int enabled="1".equals(a.get("enabled"))?1:0;
        check(!login.equals(u.login)||(enabled==1&&kind.equals("ADMIN")),"不可停用自己或移除自己的管理权限");
        if(kind.equals("BRANCH"))check(units(u).stream().anyMatch(x->x.get("code").equals(unit)),"请选择所属分公司");
        String pass=Objects.toString(a.get("password"),"");var old=rows("select digest from bn_account where login=?",login);
        check((!old.isEmpty()&&pass.isEmpty())||(pass.length()>=8&&pass.length()<=128),"新密码需要 8–128 位");
        String digest=pass.isEmpty()?(String)old.get(0).get("digest"):hash(pass,UUID.randomUUID().toString());
        if(old.isEmpty())db.update("insert into bn_account values(?,?,?,?,?)",login,digest,kind,unit,enabled);
        else db.update("update bn_account set digest=?,kind=?,unit_code=?,enabled=? where login=?",digest,kind,unit,enabled,login);
        sessions.values().removeIf(t->t.login.equals(login));log(u.login,"权限维护",login+" "+kind+" "+unit+" 启用="+enabled);
    }
    static BigDecimal number(String s,String label){check(s!=null&&s.matches("\\d{1,14}(\\.\\d{1,2})?"),label+"须为非负数，最多14位整数、2位小数");return new BigDecimal(s);}
    @Transactional @PostMapping("/rule") public Object rule(@RequestHeader("X-Bonus") String token,@RequestBody Map<String,String> a){
        lock();User u=auth(token,"ADMIN");String from=month(a.get("since_month")),to=month(a.get("until_month"));check(from.compareTo(to)<=0,"生效期间倒置");
        String v=a.getOrDefault("ver","");check(v.matches("\\d{0,8}"),"版本号错误");boolean fresh=v.isEmpty();int ver=fresh?db.queryForObject("select coalesce(max(ver),0)+1 from bn_policy",Integer.class):Integer.parseInt(v);
        var before=rows("select * from bn_policy where ver=?",ver);check(fresh||!before.isEmpty(),"版本不存在");
        check(rows("select ver from bn_policy where since_month=? and ver<>?",from,ver).isEmpty(),"生效首月已存在，请编辑原版本");
        List<Object> args=new ArrayList<>(List.of(ver,from,to));
        for(String key:List.of("base_amt","low_pct","high_pct","low_mult","mid_mult","high_mult","min_amt","max_amt")){
            BigDecimal x=number(a.get(key),key);if(!key.endsWith("amt"))check(x.compareTo(new BigDecimal("10000"))<=0,"阈值或系数过大");args.add(x);
        }
        check(((BigDecimal)args.get(4)).compareTo((BigDecimal)args.get(5))<0,"上阶阈值必须大于下阶");check(((BigDecimal)args.get(9)).compareTo((BigDecimal)args.get(10))<=0,"保底不能高于封顶");
        check(Arrays.asList("0","1").contains(a.get("veto_on")),"请选择否决开关");args.add(Integer.parseInt(a.get("veto_on")));
        if(!fresh)db.update("delete from bn_policy where ver=?",ver);
        db.update("insert into bn_policy values(?,?,?,?,?,?,?,?,?,?,?,?)",args.toArray());log(u.login,"规则保存",before+" -> "+args);
        return Map.of("ver",ver,"message","已保存，已有结果请按期间重算");
    }
    record Item(String code,BigDecimal amount,int veto){}
    void validate(User u,String type,String p,List<Item> items){
        var allowed=units(u);Set<String> seen=new HashSet<>();boolean same=true;
        for(Item i:items){
            if(allowed.stream().noneMatch(x->x.get("code").equals(i.code)))throw new Problem(403,"单位不存在或无权操作");
            check(seen.add(i.code),"重复单位："+i.code);boolean goal=type.equals("goals");check(!goal||i.amount.signum()>0,"目标不能为零");
            if(!goal)check(!rows("select 1 from bn_goal where period_key=? and unit_code=?",p,i.code).isEmpty(),i.code+" 未录入目标，请先录目标");
            var old=rows(goal?"select goal_amt as amt,0 as flag from bn_goal where period_key=? and unit_code=?":"select actual_amt as amt,veto_flag as flag from bn_fact where period_key=? and unit_code=?",p,i.code);
            if(old.isEmpty()||i.amount.compareTo((BigDecimal)old.get(0).get("amt"))!=0||i.veto!=((Number)old.get(0).get("flag")).intValue())same=false;
        }check(!same,"重复提交：本期间数据没有变化");policy(p);
    }
    Map<String,Object> policy(String p){var l=rows("select * from bn_policy where since_month<=? and until_month>=? order by since_month desc limit 1",p,p);check(!l.isEmpty(),"该期间没有有效规则");return l.get(0);}
    @Transactional @PostMapping("/goal") public Object goal(@RequestHeader("X-Bonus") String token,@RequestBody Map<String,String> a){
        lock();User u=auth(token,"BRANCH");String p=month(a.get("period"));var items=List.of(new Item(a.getOrDefault("code",u.unit),number(a.get("amount"),"目标"),0));validate(u,"goals",p,items);return save(u,"goals",p,items);
    }
    @Transactional @PostMapping("/import/{type}") public Object upload(@RequestHeader("X-Bonus") String token,@PathVariable String type,@RequestParam(required=false) String period,@RequestParam(defaultValue="false") boolean preview,@RequestParam MultipartFile file){
        if(!preview)lock();check(List.of("goals","facts").contains(type),"导入类型错误");User u=auth(token,type.equals("goals")?"BRANCH":"CITY");String p=month(period);
        var parsed=BonusExcel.parse(file,type,p,units(u));validate(u,type,p,parsed.items());return preview?parsed:save(u,type,p,parsed.items());
    }
    @Transactional @PostMapping("/recalculate") public Object recalc(@RequestHeader("X-Bonus") String token,@RequestParam(required=false) String period){
        lock();User u=auth(token,"ADMIN","CITY");String p=month(period);var items=data(u,"facts",p).stream().map(m->new Item((String)m.get("unit_code"),(BigDecimal)m.get("actual_amt"),(int)m.get("veto_flag"))).toList();check(!items.isEmpty(),"暂无完成值");return save(u,"recalc",p,items);
    }
    Object save(User u,String type,String p,List<Item> items){
        String id=UUID.randomUUID().toString();var r=policy(p);int count=0;
        for(Item i:items){
            if(type.equals("goals")){db.update("delete from bn_goal where period_key=? and unit_code=?",p,i.code);db.update("insert into bn_goal values(?,?,?,?)",p,i.code,i.amount,id);}
            if(type.equals("facts")){db.update("delete from bn_fact where period_key=? and unit_code=?",p,i.code);db.update("insert into bn_fact values(?,?,?,?,?)",p,i.code,i.amount,i.veto,id);}
            var pair=rows("select g.goal_amt,f.actual_amt,f.veto_flag from bn_goal g join bn_fact f on g.period_key=f.period_key and g.unit_code=f.unit_code where g.period_key=? and g.unit_code=?",p,i.code);
            if(pair.isEmpty())continue;
            var row=pair.get(0);BigDecimal goal=(BigDecimal)row.get("goal_amt"),actual=(BigDecimal)row.get("actual_amt"),scaled=actual.movePointRight(2);check(goal.signum()>0,"目标为零不能测算");
            String tier=scaled.compareTo(goal.multiply((BigDecimal)r.get("high_pct")))>=0?"high":scaled.compareTo(goal.multiply((BigDecimal)r.get("low_pct")))>=0?"mid":"low";
            BigDecimal factor=(BigDecimal)r.get(tier+"_mult"),raw=factor.multiply((BigDecimal)r.get("base_amt")),pay=raw.max((BigDecimal)r.get("min_amt")).min((BigDecimal)r.get("max_amt"));
            boolean veto=(int)row.get("veto_flag")==1&&(int)r.get("veto_on")==1;
            String reason=veto?"否决":pay.compareTo(raw)>0?"保底":pay.compareTo(raw)<0?"封顶":tier.equals("high")?"高阶":tier.equals("mid")?"中阶":"低阶";
            db.update("delete from bn_result where period_key=? and unit_code=?",p,i.code);
            db.update("insert into bn_result values(?,?,?,?,?,?,?,?,?,?,?)",p,i.code,goal,actual,row.get("veto_flag"),scaled.divide(goal,4,RoundingMode.HALF_UP),factor,veto?BigDecimal.ZERO:pay.setScale(2,RoundingMode.HALF_UP),r.get("ver"),reason,id);count++;
        }
        db.update("insert into bn_batch(batch_id,period_key,action_type,actor,item_count) values(?,?,?,?,?)",id,p,type,u.login,items.size());log(u.login,type,p+" "+id+" "+items);
        return Map.of("batch",id,"message","已处理 "+items.size()+" 条，测算 "+count+" 条"+(count==0?"，等待完成值":""));
    }
    @GetMapping("/excel/{type}") public ResponseEntity<byte[]> excel(@RequestHeader("X-Bonus") String token,@PathVariable String type,@RequestParam(required=false) String period) throws java.io.IOException {
        User u=auth(token);String p=month(period);check(List.of("goals","facts","results").contains(type),"未知表格");return ResponseEntity.ok().header("Content-Disposition","attachment; filename=bonus-"+type+"-"+p+".xlsx").contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(BonusExcel.write(type,p,type.equals("results")?data(u,type,p):units(u)));
    }
}
