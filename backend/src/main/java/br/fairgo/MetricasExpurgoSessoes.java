package br.fairgo;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.jmx.export.annotation.ManagedAttribute;
import org.springframework.jmx.export.annotation.ManagedResource;
import org.springframework.stereotype.Component;

/** Métricas agregadas do expurgo periódico de sessões Driver, sem identificadores ou segredos. */
@Component
@ManagedResource(objectName = "br.fairgo:type=ExpurgoSessoesDriver")
public class MetricasExpurgoSessoes {
    private final LongAdder execucoes = new LongAdder();
    private final LongAdder falhas = new LongAdder();
    private final LongAdder sessoesRemovidas = new LongAdder();
    private final LongAdder nanosExecucao = new LongAdder();
    private final AtomicLong ultimoLoteRemovido = new AtomicLong();

    void registrarExecucao(long removidas, long nanos) {
        execucoes.increment();
        sessoesRemovidas.add(removidas);
        nanosExecucao.add(nanos);
        ultimoLoteRemovido.set(removidas);
    }

    void registrarFalha(long nanos) {
        execucoes.increment();
        falhas.increment();
        nanosExecucao.add(nanos);
    }

    @ManagedAttribute public long getExecucoes() { return execucoes.sum(); }
    @ManagedAttribute public long getFalhas() { return falhas.sum(); }
    @ManagedAttribute public long getSessoesRemovidas() { return sessoesRemovidas.sum(); }
    @ManagedAttribute public long getUltimoLoteRemovido() { return ultimoLoteRemovido.get(); }
    @ManagedAttribute public long getNanosExecucao() { return nanosExecucao.sum(); }
}
