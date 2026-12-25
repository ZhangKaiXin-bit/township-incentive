package app.bonus;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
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
import static app.bonus.Performance.*;

@RestController
@RequestMapping("/api/bonus/performance")
class PerformanceController {
    private final PerformanceService service;

    PerformanceController(PerformanceService service) { this.service = service; }

    @GetMapping
    public Overview overview(@RequestHeader("X-Bonus") String token, @RequestParam(required = false) String period) {
        return service.overview(token, month(period));
    }

    @GetMapping("/rules")
    public List<Rule> rules(@RequestHeader("X-Bonus") String token) {
        return service.rules(token);
    }

    @PostMapping("/rules")
    public Object saveRule(@RequestHeader("X-Bonus") String token, @RequestBody Rule rule) {
        return service.saveRule(token, rule);
    }

    @PostMapping("/goals")
    public Object goal(@RequestHeader("X-Bonus") String token, @RequestParam(required = false) String period,
                       @RequestBody Goal goal) {
        return service.submitGoal(token, month(period), goal);
    }

    record BranchScore(String unit, String town, BigDecimal branchScore) {}

    @PostMapping("/branch-score")
    public Object score(@RequestHeader("X-Bonus") String token, @RequestParam(required = false) String period,
                        @RequestBody BranchScore score) {
        return service.submitScore(token, month(period), score.unit(), score.town(), score.branchScore());
    }

    @PostMapping("/facts")
    public Object facts(@RequestHeader("X-Bonus") String token, @RequestParam(required = false) String period,
                        @RequestBody Facts facts) {
        return service.submitFacts(token, month(period), facts);
    }

    @PostMapping("/import/{type}")
    public Object upload(@RequestHeader("X-Bonus") String token, @PathVariable String type,
                         @RequestParam(required = false) String period,
                         @RequestParam(defaultValue = "false") boolean preview, @RequestParam MultipartFile file) {
        return service.upload(token, month(period), type, preview, file);
    }

    @PostMapping("/recalculate")
    public Object recalculate(@RequestHeader("X-Bonus") String token, @RequestParam(required = false) String period) {
        return service.recalculate(token, month(period));
    }

    @GetMapping("/excel/{type}")
    public ResponseEntity<byte[]> excel(@RequestHeader("X-Bonus") String token, @PathVariable String type,
                                        @RequestParam(required = false) String period) throws IOException {
        String current = month(period);
        return BonusController.download("performance-" + type + "-" + current, service.excel(token, current, type));
    }
}
