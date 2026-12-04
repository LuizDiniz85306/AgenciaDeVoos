import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

public final class GerenciadorBase implements AutoCloseable {

    private final Path pastaDados = Path.of("dados").toAbsolutePath().normalize();
    private final Supplier<AgenciaService> abrirServico;
    private AgenciaService servico;

    public GerenciadorBase() {
        this(AgenciaService::new);
    }

    GerenciadorBase(Supplier<AgenciaService> abrirServico) {
        this.abrirServico = java.util.Objects.requireNonNull(abrirServico);
        servico = abrirServico.get();
    }

    public synchronized AgenciaService getServico() {
        if (servico == null) {
            throw new IllegalStateException("A base de dados não está disponível.");
        }
        return servico;
    }

    public synchronized BackupService.ResultadoBackup gerarBackup(Path destino) throws Exception {
        getServico();
        Exception falha = null;
        BackupService.ResultadoBackup resultado = null;
        try {
            servico.close();
        } catch (Exception e) {
            falha = e;
        } finally {
            servico = null;
        }
        if (falha == null) {
            try {
                resultado = BackupService.gerar(pastaDados, destino);
            } catch (Exception e) {
                falha = e;
            }
        }
        try {
            servico = abrirServico.get();
            verificarIntegridade(servico);
        } catch (Exception e) {
            if (falha == null) falha = e;
            else falha.addSuppressed(e);
        }
        if (falha != null) throw falha;
        return resultado;
    }

    public synchronized Path restaurarBackup(Path backup) throws Exception {
        getServico();
        Path pastaPai = pastaDados.getParent();
        Path temporaria = Files.createTempDirectory(pastaPai, ".dados-restaurando-");
        Path preservados = pastaPai.resolve(".bases-antes-restauracao");
        Path anterior = preservados.resolve("dados-" + UUID.randomUUID());
        boolean servicoFechado = false;
        boolean anteriorMovido = false;
        boolean restauradoMovido = false;
        try {
            BackupService.extrairValidado(backup, temporaria);
            ValidadorBase.validar(temporaria);
            Files.createDirectories(preservados);
            try {
                servico.close();
            } finally {
                servico = null;
                servicoFechado = true;
            }
            mover(pastaDados, anterior);
            anteriorMovido = true;
            mover(temporaria, pastaDados);
            restauradoMovido = true;
            servico = abrirServico.get();
            verificarIntegridade(servico);
            return anterior;
        } catch (Exception falha) {
            if (servicoFechado) {
                if (servico != null) {
                    try {
                        servico.close();
                    } catch (Exception e) {
                        falha.addSuppressed(e);
                    } finally {
                        servico = null;
                    }
                }
                if (restauradoMovido) {
                    Path rejeitado = preservados.resolve("restauracao-rejeitada-" + UUID.randomUUID());
                    try {
                        mover(pastaDados, rejeitado);
                    } catch (Exception e) {
                        falha.addSuppressed(e);
                    }
                }
                if (anteriorMovido) {
                    try {
                        mover(anterior, pastaDados);
                    } catch (Exception e) {
                        falha.addSuppressed(e);
                    }
                }
                try {
                    servico = abrirServico.get();
                    verificarIntegridade(servico);
                } catch (Exception e) {
                    falha.addSuppressed(e);
                }
            }
            if (!servicoFechado) {
                throw new IOException("O backup foi rejeitado antes de alterar a base ativa: "
                        + falha.getMessage(), falha);
            }
            if (servico != null) {
                throw new IOException("A restauração falhou; a base anterior foi recuperada: "
                        + falha.getMessage(), falha);
            }
            throw new IOException("A restauração falhou e a base não pôde ser reaberta. "
                    + "Verifique a cópia preservada em " + preservados + ": "
                    + falha.getMessage(), falha);
        } finally {
            limparTemporaria(temporaria, pastaPai);
        }
    }

    private static void verificarIntegridade(AgenciaService agencia) {
        Set<Long> paresPorCliente = new HashSet<>();
        Set<Long> paresPorVoo = new HashSet<>();
        for (Cliente cliente : agencia.listarClientes()) {
            if (agencia.buscarCliente(cliente.getId()) == null) {
                throw new IllegalStateException("Falha na busca pelo ID do cliente " + cliente.getId() + ".");
            }
            for (Voo voo : agencia.listarVoosDoCliente(cliente.getId())) {
                paresPorCliente.add(chave(cliente.getId(), voo.getId()));
            }
        }
        for (Voo voo : agencia.listarVoos()) {
            if (agencia.buscarVoo(voo.getId()) == null) {
                throw new IllegalStateException("Falha na busca pelo ID do voo " + voo.getId() + ".");
            }
            for (Cliente cliente : agencia.listarClientesDoVoo(voo.getId())) {
                paresPorVoo.add(chave(cliente.getId(), voo.getId()));
            }
        }
        if (!paresPorCliente.equals(paresPorVoo)) {
            throw new IllegalStateException("As consultas de check-in nos dois sentidos não coincidem.");
        }
    }

    private static long chave(int idCliente, int idVoo) {
        return ((long) idCliente << 32) | (idVoo & 0xFFFFFFFFL);
    }

    private static void mover(Path origem, Path destino) throws IOException {
        try {
            Files.move(origem, destino, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(origem, destino);
        }
    }

    private static void limparTemporaria(Path temporaria, Path pastaPai) throws IOException {
        if (!temporaria.normalize().startsWith(pastaPai.normalize())
                || !temporaria.getFileName().toString().startsWith(".dados-restaurando-")) {
            throw new IOException("A pasta temporária da restauração é inválida.");
        }
        if (!Files.exists(temporaria)) return;
        Files.walkFileTree(temporaria, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path arquivo, BasicFileAttributes atributos) throws IOException {
                Files.delete(arquivo);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path diretorio, IOException erro) throws IOException {
                if (erro != null) throw erro;
                Files.delete(diretorio);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    @Override
    public synchronized void close() {
        if (servico != null) {
            try {
                servico.close();
            } finally {
                servico = null;
            }
        }
    }
}
