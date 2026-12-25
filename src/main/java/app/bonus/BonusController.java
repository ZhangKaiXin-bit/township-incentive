package app.bonus;

import java.io.IOException;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import static app.bonus.BonusProblem.month;

@RestController
@RequestMapping("/api/bonus")
public class BonusController {
    private final BonusAccess access;
    private final LegacyBonusService legacy;

    BonusController(BonusAccess access, LegacyBonusService legacy) {
        this.access = access;
        this.legacy = legacy;
    }

    @PostMapping("/login")
    public Object login(@RequestBody Map<String, String> body) {
        return access.login(body);
    }

    @PostMapping("/logout")
    public void logout(@RequestHeader("X-Bonus") String token) {
        access.logout(token);
    }

    @PostMapping("/account")
    public void account(@RequestHeader("X-Bonus") String token, @RequestBody Map<String, String> body) {
        access.account(token, body);
    }

    @GetMapping("/data/{type}")
    public Object query(@RequestHeader("X-Bonus") String token, @PathVariable String type,
                        @RequestParam(required = false) String period) {
        return legacy.query(token, type, month(period));
    }

    @PostMapping("/rule")
    public Object rule(@RequestHeader("X-Bonus") String token, @RequestBody Map<String, String> body) {
        return legacy.rule(token, body);
    }

    @PostMapping("/goal")
    public Object goal(@RequestHeader("X-Bonus") String token, @RequestBody Map<String, String> body) {
        return legacy.goal(token, body);
    }

    @PostMapping("/import/{type}")
    public Object upload(@RequestHeader("X-Bonus") String token, @PathVariable String type,
                         @RequestParam(required = false) String period,
                         @RequestParam(defaultValue = "false") boolean preview, @RequestParam MultipartFile file) {
        return legacy.upload(token, type, month(period), preview, file);
    }

    @PostMapping("/recalculate")
    public Object recalculate(@RequestHeader("X-Bonus") String token, @RequestParam(required = false) String period) {
        return legacy.recalculate(token, month(period));
    }

    @GetMapping("/excel/{type}")
    public ResponseEntity<byte[]> excel(@RequestHeader("X-Bonus") String token, @PathVariable String type,
                                        @RequestParam(required = false) String period) throws IOException {
        String current = month(period);
        return download("bonus-" + type + "-" + current, legacy.excel(token, type, current));
    }

    static ResponseEntity<byte[]> download(String name, byte[] content) {
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=" + name + ".xlsx")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(content);
    }
}
