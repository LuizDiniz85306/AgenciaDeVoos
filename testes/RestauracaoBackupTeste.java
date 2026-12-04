import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

public final class RestauracaoBackupTeste {
    private static final Path RAIZ = Path.of("").toAbsolutePath();
    private static final Path DADOS = RAIZ.resolve("dados");
    private static int verificacoes;

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("--validar")) {
            ValidadorBase.validar(Path.of(args[1]));
            System.out.println("Estrutura da base válida: " + args[1]);
            return;
        }
        if (Files.exists(DADOS)) throw new AssertionError("Execute em uma pasta temporária sem dados.");
        Path backups = Files.createDirectory(RAIZ.resolve("backups"));
        Path vazio = backups.resolve("vazio-legitimo.avb");
        Path populado = backups.resolve("populado.avb");
        int idCliente;
        int idSegundo;
        int idVoo;
        int idOutroVoo;

        try (GerenciadorBase base = new GerenciadorBase()) {
            base.gerarBackup(vazio);
            conferir(base.getServico().listarClientes().isEmpty(), "Base nova deve começar vazia");
            conferir(base.getServico().listarVoos().isEmpty(), "Base nova não deve ter voos");
            Cliente primeiro = new Cliente("Ana Teste", "11111111111", "31999990000", "ana@teste.local");
            Cliente segundo = new Cliente("Bruno Teste", "22222222222", "31999990001", "bruno@teste.local");
            base.getServico().getClienteDAO().incluirCliente(primeiro);
            base.getServico().getClienteDAO().incluirCliente(segundo);
            idCliente = primeiro.getId();
            idSegundo = segundo.getId();
            Voo voo = new Voo("TST-401", "Belo Horizonte", "Recife", "10/01/2027", "08:30", "320,00", "Confirmado");
            Voo outro = new Voo("TST-402", "Recife", "Salvador", "11/01/2027", "09:30", "280,00", "Programado");
            base.getServico().salvarVoo(voo);
            base.getServico().salvarVoo(outro);
            idVoo = voo.getId();
            idOutroVoo = outro.getId();
            base.getServico().associarClienteAoVoo(idCliente, idVoo);
            base.getServico().associarClienteAoVoo(idSegundo, idVoo);
            base.getServico().associarClienteAoVoo(idCliente, idOutroVoo);
            base.gerarBackup(populado);

            Cliente extra = new Cliente("Extra", "33333333333", "31999990002", "extra@teste.local");
            base.getServico().getClienteDAO().incluirCliente(extra);
            base.restaurarBackup(populado);
            conferir(base.getServico().buscarCliente(extra.getId()) == null, "Restauração deve remover alteração posterior");
            conferirPopulado(base, idCliente, idSegundo, idVoo, idOutroVoo);

            Path semIndices = criarVariacao(backups, populado, "sem-indices", pasta -> {
                excluir(pasta.resolve("clientes/clientes.db.hash.dir.db"));
                excluir(pasta.resolve("clientes/clientes.db.hash.buckets.db"));
                excluir(pasta.resolve("voos/voos.db.hash.dir.db"));
                excluir(pasta.resolve("voos/voos.db.hash.buckets.db"));
                excluir(pasta.resolve("associacoes/clientes_voos.cliente.bplus.db"));
                excluir(pasta.resolve("associacoes/clientes_voos.voo.bplus.db"));
            });
            base.restaurarBackup(semIndices);
            conferirPopulado(base, idCliente, idSegundo, idVoo, idOutroVoo);
            base.restaurarBackup(populado);

            Path faseII = criarVariacao(backups, populado, "fase-ii", pasta -> {
                atribuirFkLegada(pasta.resolve("voos/voos.db"), idCliente);
                excluirArvore(pasta.resolve("associacoes"));
            });
            base.restaurarBackup(faseII);
            conferir(base.getServico().listarVoosDoCliente(idCliente).size() == 1,
                    "O vínculo da Fase II deve ser migrado");
            base.restaurarBackup(populado);
            conferirPopulado(base, idCliente, idSegundo, idVoo, idOutroVoo);

            rejeitar(base, criarVariacao(backups, populado, "sem-clientes",
                    pasta -> excluir(pasta.resolve("clientes/clientes.db"))), "clientes.db", idCliente);
            rejeitar(base, criarVariacao(backups, populado, "sem-voos",
                    pasta -> excluir(pasta.resolve("voos/voos.db"))), "voos.db", idCliente);
            rejeitar(base, criarVariacao(backups, populado, "sem-intermediario",
                    pasta -> excluir(pasta.resolve("associacoes/clientes_voos.db"))), "clientes_voos.db", idCliente);
            rejeitar(base, criarVariacao(backups, populado, "sem-pasta-associacoes",
                    pasta -> excluirArvore(pasta.resolve("associacoes"))), "clientes_voos.db", idCliente);
            rejeitar(base, criarVariacao(backups, populado, "cliente-truncado",
                    pasta -> truncar(pasta.resolve("clientes/clientes.db"), 4)), "clientes.db", idCliente);
            rejeitar(base, criarVariacao(backups, populado, "voo-truncado",
                    pasta -> truncar(pasta.resolve("voos/voos.db"), 14)), "voos.db", idCliente);
            rejeitar(base, criarVariacao(backups, populado, "intermediario-truncado",
                    pasta -> truncar(pasta.resolve("associacoes/clientes_voos.db"), 9)), "clientes_voos.db", idCliente);
            rejeitar(base, criarVariacao(backups, populado, "marcador-truncado",
                    pasta -> truncar(pasta.resolve("associacoes/migracao_fase_iii_v1.done"), 3)), "migração", idCliente);
            rejeitar(base, criarVariacao(backups, populado, "sem-marcador",
                    pasta -> excluir(pasta.resolve("associacoes/migracao_fase_iii_v1.done"))), "migracao_fase_iii_v1.done", idCliente);
            rejeitar(base, criarVariacao(backups, populado, "lapide-invalida",
                    pasta -> alterarByte(pasta.resolve("clientes/clientes.db"), 12, (byte) 'X')), "clientes.db", idCliente);

            Path pastaVazia = Files.createDirectory(RAIZ.resolve("origem-vazia"));
            Path backupPastaVazia = backups.resolve("pasta-vazia.avb");
            BackupService.gerar(pastaVazia, backupPastaVazia);
            rejeitar(base, backupPastaVazia, "clientes.db", idCliente);

            Path pastaArbitraria = Files.createDirectory(RAIZ.resolve("origem-arbitraria"));
            Files.writeString(pastaArbitraria.resolve("qualquer.txt"), "conteúdo sem base");
            Path backupArbitrario = backups.resolve("arbitrario.avb");
            BackupService.gerar(pastaArbitraria, backupArbitrario);
            rejeitar(base, backupArbitrario, "clientes.db", idCliente);

            byte[] bytes = Files.readAllBytes(populado);
            Path backupCorrompido = backups.resolve("corrompido.avb");
            bytes[bytes.length / 2] ^= 1;
            Files.write(backupCorrompido, bytes);
            rejeitar(base, backupCorrompido, null, idCliente);
            Path backupTruncado = backups.resolve("truncado.avb");
            Files.write(backupTruncado, Arrays.copyOf(bytes, bytes.length - 10));
            rejeitar(base, backupTruncado, null, idCliente);

            base.restaurarBackup(vazio);
            conferir(base.getServico().listarClientes().isEmpty(), "Backup legítimo vazio deve ser aceito");
            conferir(base.getServico().listarVoos().isEmpty(), "Backup legítimo vazio não tem voos");
            base.restaurarBackup(populado);
            conferirPopulado(base, idCliente, idSegundo, idVoo, idOutroVoo);
        }

        AtomicInteger aberturas = new AtomicInteger();
        try (GerenciadorBase base = new GerenciadorBase(() -> {
            if (aberturas.incrementAndGet() == 2) throw new IllegalStateException("Falha simulada na reabertura");
            return new AgenciaService();
        })) {
            boolean falhou = false;
            try {
                base.restaurarBackup(vazio);
            } catch (IOException e) {
                falhou = e.getMessage().contains("base anterior foi recuperada");
            }
            conferir(falhou, "A reabertura simulada deve provocar recuperação");
            conferirPopulado(base, idCliente, idSegundo, idVoo, idOutroVoo);
            conferir(aberturas.get() == 3, "A base anterior deve ter sido reaberta");
        }
        System.out.println("OK: " + verificacoes + " verificações de restauração.");
    }

    private static Path criarVariacao(Path backups, Path original, String nome, Consumer<Path> alterar)
            throws Exception {
        Path extraida = Files.createDirectory(RAIZ.resolve("origem-" + nome));
        BackupService.extrairValidado(original, extraida);
        alterar.accept(extraida);
        Path destino = backups.resolve(nome + ".avb");
        BackupService.gerar(extraida, destino);
        return destino;
    }

    private static void rejeitar(GerenciadorBase base, Path backup, String trecho, int idCliente)
            throws Exception {
        Map<String, byte[]> antes = capturarDados();
        boolean rejeitado = false;
        try {
            base.restaurarBackup(backup);
        } catch (IOException e) {
            rejeitado = e.getMessage().contains("antes de alterar a base ativa")
                    && (trecho == null || e.getMessage().contains(trecho));
        }
        conferir(rejeitado, "Backup deveria ser rejeitado antes da troca: " + backup.getFileName());
        Map<String, byte[]> depois = capturarDados();
        conferir(antes.keySet().equals(depois.keySet()), "Arquivos da base ativa mudaram");
        for (String nome : antes.keySet()) {
            conferir(Arrays.equals(antes.get(nome), depois.get(nome)), "Bytes alterados em " + nome);
        }
        conferir(base.getServico().buscarCliente(idCliente) != null,
                "Serviço deve permanecer utilizável após rejeição");
    }

    private static Map<String, byte[]> capturarDados() throws IOException {
        Map<String, byte[]> resultado = new HashMap<>();
        try (Stream<Path> arquivos = Files.walk(DADOS)) {
            for (Path arquivo : arquivos.filter(Files::isRegularFile).toList()) {
                resultado.put(DADOS.relativize(arquivo).toString(), Files.readAllBytes(arquivo));
            }
        }
        return resultado;
    }

    private static void conferirPopulado(GerenciadorBase base, int idCliente, int idSegundo,
                                        int idVoo, int idOutroVoo) {
        AgenciaService agencia = base.getServico();
        conferir("Ana Teste".equals(agencia.buscarCliente(idCliente).getNome()), "ID e nome do cliente");
        conferir("Bruno Teste".equals(agencia.buscarCliente(idSegundo).getNome()), "Segundo cliente");
        conferir("TST-401".equals(agencia.buscarVoo(idVoo).getCodigo()), "ID e código do voo");
        conferir("TST-402".equals(agencia.buscarVoo(idOutroVoo).getCodigo()), "Segundo voo");
        conferir(agencia.listarVoosDoCliente(idCliente).size() == 2, "Voos do cliente");
        conferir(agencia.listarClientesDoVoo(idVoo).size() == 2, "Clientes do voo");
        conferir(agencia.listarClientesDoVoo(idOutroVoo).size() == 1, "Outro sentido do vínculo");
    }

    private static void conferir(boolean condicao, String mensagem) {
        verificacoes++;
        if (!condicao) throw new AssertionError(mensagem);
    }

    private static void excluir(Path arquivo) {
        try { Files.delete(arquivo); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static void truncar(Path arquivo, int tamanho) {
        try { Files.write(arquivo, Arrays.copyOf(Files.readAllBytes(arquivo), tamanho)); }
        catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static void alterarByte(Path arquivo, int posicao, byte valor) {
        try {
            byte[] bytes = Files.readAllBytes(arquivo);
            bytes[posicao] = valor;
            Files.write(arquivo, bytes);
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static void atribuirFkLegada(Path caminho, int idCliente) {
        try (RandomAccessFile arquivo = new RandomAccessFile(caminho.toFile(), "rw")) {
            arquivo.seek(12);
            if (arquivo.readUnsignedByte() != ' ') throw new AssertionError("Voo legado não encontrado");
            int tamanho = arquivo.readUnsignedShort();
            byte[] dados = new byte[tamanho];
            arquivo.readFully(dados);
            Voo voo = new Voo();
            voo.fromByteArray(dados);
            voo.setIdCliente(idCliente);
            byte[] modificado = voo.toByteArray();
            if (modificado.length != tamanho) throw new AssertionError("Formato legado inesperado");
            arquivo.seek(15);
            arquivo.write(modificado);
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static void excluirArvore(Path pasta) {
        if (!pasta.startsWith(RAIZ) || !pasta.getFileName().toString().equals("associacoes")) {
            throw new IllegalArgumentException("Pasta de teste inesperada");
        }
        try (Stream<Path> entradas = Files.walk(pasta)) {
            for (Path entrada : entradas.sorted((a, b) -> b.compareTo(a)).toList()) Files.delete(entrada);
        } catch (IOException e) { throw new IllegalStateException(e); }
    }
}
