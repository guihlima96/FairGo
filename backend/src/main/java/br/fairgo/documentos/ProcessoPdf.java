package br.fairgo.documentos;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
public abstract class ProcessoPdf {
    public static final class Ocupado extends IOException {}
    public static final class SaidaExcedida extends IOException {}
    private static final int LIMITE = FormatoDocumento.LIMITE_BYTES;
    private static final Semaphore VAGAS = new Semaphore(2);
    protected static byte[] processar(byte[] dados, Class<?> trabalhador) throws IOException {
        return processar(dados, trabalhador, new String[0]);
    }

    protected static byte[] processar(byte[] dados, Class<?> trabalhador, String... args) throws IOException {
        FormatoDocumento.conferirEntrada(dados);
        if (!VAGAS.tryAcquire()) throw new Ocupado();
        try {
            return executar(dados, trabalhador, args);
        } finally {
            VAGAS.release();
        }
    }

    private static byte[] executar(byte[] dados, Class<?> trabalhador, String... args) throws IOException {
        String classe = trabalhador.getName();
        boolean jar = ProcessoPdf.class.getResource("ProcessoPdf.class").toString().contains("BOOT-INF/");
        var comando = new ArrayList<String>();
        comando.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        comando.add("-Xmx160m");
        comando.add("-XX:MaxDirectMemorySize=16m");
        comando.add("-Djava.awt.headless=true");
        comando.add("-Dloader.main=" + classe);
        comando.add("-cp");
        comando.add(System.getProperty("java.class.path"));
        comando.add(jar ? "org.springframework.boot.loader.launch.PropertiesLauncher" : classe);
        Collections.addAll(comando, args);
        var pb = new ProcessBuilder(comando);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        pb.environment().keySet().removeIf(k -> !Set.of("SYSTEMROOT","WINDIR","TMP","TEMP","LANG").contains(k.toUpperCase(Locale.ROOT)));
        Process processo = pb.start();
        var io = Executors.newFixedThreadPool(2);
        try {
            var envio = io.submit(() -> {
                try (var destino = processo.getOutputStream()) {
                    destino.write(dados);
                }
                return null;
            });
            var leitura = io.submit(() -> {
                try (var origem = processo.getInputStream()) {
                    return origem.readNBytes(LIMITE + 1);
                }
            });
            if (!processo.waitFor(15, TimeUnit.SECONDS)) throw new java.net.SocketTimeoutException("Tempo de processamento excedido");
            if (processo.exitValue() == 2) throw new SaidaExcedida();
            if (processo.exitValue() != 0) throw new IOException("PDF inválido");
            envio.get();
            byte[] copia = leitura.get();
            if (copia.length > LIMITE) throw new IOException("Saída inválida");
            return copia;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } catch (ExecutionException e) {
            throw new IOException(e.getCause());
        } finally {
            if (processo.isAlive()) processo.destroyForcibly().onExit().join();
            io.shutdownNow();
        }
    }

}
