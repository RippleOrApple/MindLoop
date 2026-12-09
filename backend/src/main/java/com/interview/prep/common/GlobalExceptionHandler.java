package com.interview.prep.common;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
@RestControllerAdvice
public class GlobalExceptionHandler {
    /** 将业务参数错误转换为中文响应。 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Result<Void>> invalid(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(new Result<>(400,e.getMessage(),null));
    }
    /** 返回字段校验的具体提示。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Void>> validation(MethodArgumentNotValidException e) {
        return invalid(new IllegalArgumentException(e.getBindingResult().getFieldErrors().get(0).getDefaultMessage()));
    }
    /** 统一处理上传体积超限。 */
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<Result<Void>> oversized() {
        return ResponseEntity.status(413).body(new Result<>(413,"资料大小不能超过 100MB",null));
    }
    /** 将未预期的服务错误转为统一响应。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> unexpected(Exception e) {
        return ResponseEntity.internalServerError().body(new Result<>(500,"服务处理失败，请稍后重试",null));
    }
}
