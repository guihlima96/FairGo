package br.fairgo;

import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

@RestControllerAdvice(assignableTypes = {ContaDriver.class, ContatoDriver.class})
class ErrosEntradaDriver {
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    @ResponseStatus(BAD_REQUEST)
    void entradaInvalida() {}
}
