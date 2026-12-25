package app.bonus;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice(basePackageClasses = BonusController.class)
class BonusErrors {
    @ExceptionHandler(BonusProblem.class)
    ResponseEntity<?> error(BonusProblem problem) {
        return ResponseEntity.status(problem.status).body(Map.of("message", problem.getMessage()));
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<?> missingToken() {
        return error(new BonusProblem(401, "请重新登录"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> invalidRequest() {
        return error(new BonusProblem(400, "请检查输入字段及数值格式"));
    }

    @ExceptionHandler({MissingServletRequestPartException.class, MaxUploadSizeExceededException.class})
    ResponseEntity<?> missingFile() {
        return error(new BonusProblem(400, "请选择非空且不超过 5 MB 的 Excel 文件"));
    }
}
