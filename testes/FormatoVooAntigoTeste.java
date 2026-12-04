import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

public final class FormatoVooAntigoTeste {
    private static final Path RAIZ = Path.of("").toAbsolutePath();
    private static final Path DADOS = RAIZ.resolve("dados");
    private static int verificacoes;

    private record Slot(long posicao, int tamanho, byte[] dados) { }

    public static void main(String[] args) throws Exception {
        if (Files.exists(DADOS)) throw new AssertionError("Execute em uma pasta temporária sem dados.");
        Path backups = Files.createDirectory(RAIZ.resolve("backups"));
        int idCliente;
        int idAntigo;
        try (GerenciadorBase base = new GerenciadorBase()) {
            Cliente cliente = new Cliente("Cliente Antigo", "44444444444", "31999990003", "antigo@teste.local");
            base.getServico().getClienteDAO().incluirCliente(cliente);
            Voo voo = novoVoo("OLD-101", "Belo Horizonte", "Recife");
            base.getServico().salvarVoo(voo);
            idCliente = cliente.getId();
            idAntigo = voo.getId();
        }

        Path arquivoVoos = DADOS.resolve("voos/voos.db");
        converterVooUnicoParaFormatoAntigo(arquivoVoos);
        excluirAssociacoes(DADOS.resolve("associacoes"));

        try (GerenciadorBase base = new GerenciadorBase()) {
            conferir(Files.isRegularFile(DADOS.resolve("associacoes/migracao_fase_iii_v1.done")),
                    "A abertura normal deve migrar a base antiga");
            conferir(base.getServico().buscarCliente(idCliente) != null, "Cliente antigo deve abrir");
            Voo antigo = base.getServico().buscarVoo(idAntigo);
            conferir(antigo != null && antigo.getIdCliente() == -1 && antigo.getCodigo().equals("OLD-101"),
                    "O voo antigo sem extensão deve abrir sem ser regravado");
            conferir(comprimentoBase(lerSlot(arquivoVoos, idAntigo).dados())
                    == lerSlot(arquivoVoos, idAntigo).tamanho(), "A migração preservou o formato antigo");

            Path backupAntigo = backups.resolve("migrado-com-voo-antigo.avb");
            base.gerarBackup(backupAntigo);
            Voo posterior = novoVoo("NEW-202", "São Paulo", "Salvador");
            base.getServico().salvarVoo(posterior);
            base.restaurarBackup(backupAntigo);
            conferir(base.getServico().buscarVoo(posterior.getId()) == null,
                    "A restauração deve remover voo incluído após o backup");
            conferir(base.getServico().buscarCliente(idCliente).getNome().equals("Cliente Antigo"),
                    "Cliente e ID antigos restaurados");
            conferir(base.getServico().buscarVoo(idAntigo).getCodigo().equals("OLD-101"),
                    "Voo e ID antigos restaurados");

            Voo atual = novoVoo("NEW-203", "Recife", "Fortaleza");
            base.getServico().salvarVoo(atual);
            int idAtual = atual.getId();
            Path misto = backups.resolve("voos-antigo-e-atual.avb");
            base.gerarBackup(misto);
            base.restaurarBackup(misto);
            conferir(base.getServico().buscarVoo(idAntigo).getCodigo().equals("OLD-101"),
                    "Formato antigo aceito na base mista");
            conferir(base.getServico().buscarVoo(idAtual).getCodigo().equals("NEW-203"),
                    "Formato atual aceito na base mista");

            Voo grande = novoVoo("BIG-301", "Origem com nome comprido para testar espaco reaproveitado",
                    "Destino com nome comprido para testar preenchimento");
            base.getServico().salvarVoo(grande);
            long posicaoGrande = lerSlot(arquivoVoos, grande.getId()).posicao();
            base.getServico().excluirVoo(grande.getId());
            Voo pequeno = novoVoo("SML-302", "Rio", "Natal");
            base.getServico().salvarVoo(pequeno);
            Slot reaproveitado = lerSlot(arquivoVoos, pequeno.getId());
            conferir(reaproveitado.posicao() == posicaoGrande, "O espaço excluído deve ser reutilizado");
            conferir(reaproveitado.tamanho() > pequeno.toByteArray().length,
                    "O slot reutilizado deve conter bytes de preenchimento");
            Path preenchido = backups.resolve("slot-reaproveitado.avb");
            base.gerarBackup(preenchido);
            base.restaurarBackup(preenchido);
            conferir(base.getServico().buscarVoo(pequeno.getId()).getCodigo().equals("SML-302"),
                    "Voo em slot reutilizado deve ser restaurado");
            conferir(base.getServico().buscarVoo(idAntigo).getCodigo().equals("OLD-101"),
                    "Voo antigo preservado após restauração do slot reutilizado");

            Voo ultimo = novoVoo("END-303", "Curitiba", "Manaus");
            base.getServico().salvarVoo(ultimo);
            Path completo = backups.resolve("completo.avb");
            base.gerarBackup(completo);
            rejeitar(base, variar(backups, completo, "extensao-truncada", pasta ->
                    truncarExtensaoFinal(pasta.resolve("voos/voos.db"), ultimo.getId())), idCliente, idAntigo);
            rejeitar(base, variar(backups, completo, "marcador-invalido", pasta ->
                    invalidarMarcador(pasta.resolve("voos/voos.db"), ultimo.getId())), idCliente, idAntigo);
        }
        System.out.println("OK: " + verificacoes + " verificações com voos antigos e slots reutilizados.");
    }

    private static Voo novoVoo(String codigo, String origem, String destino) {
        return new Voo(codigo, origem, destino, "12/01/2027", "10:30", "250,00", "Programado");
    }

    private static void converterVooUnicoParaFormatoAntigo(Path caminho) throws Exception {
        try (RandomAccessFile arquivo = new RandomAccessFile(caminho.toFile(), "rw")) {
            arquivo.seek(12);
            conferir(arquivo.readUnsignedByte() == ' ', "Primeiro voo ativo");
            int tamanho = arquivo.readUnsignedShort();
            byte[] dados = new byte[tamanho];
            arquivo.readFully(dados);
            int base = comprimentoBase(dados);
            conferir(tamanho == base + 8 && arquivo.getFilePointer() == arquivo.length(),
                    "O voo novo inicial deve ocupar o último slot, sem preenchimento");
            arquivo.seek(13);
            arquivo.writeShort(base);
            arquivo.setLength(15L + base);
        }
    }

    private static int comprimentoBase(byte[] dados) throws IOException {
        try (ByteArrayInputStream bytes = new ByteArrayInputStream(dados);
             DataInputStream entrada = new DataInputStream(bytes)) {
            entrada.readInt();
            for (int i = 0; i < 7; i++) entrada.readUTF();
            return dados.length - bytes.available();
        }
    }

    private static Slot lerSlot(Path caminho, int id) throws Exception {
        try (RandomAccessFile arquivo = new RandomAccessFile(caminho.toFile(), "r")) {
            arquivo.seek(12);
            while (arquivo.getFilePointer() < arquivo.length()) {
                long posicao = arquivo.getFilePointer();
                int lapide = arquivo.readUnsignedByte();
                int tamanho = arquivo.readUnsignedShort();
                byte[] dados = new byte[tamanho];
                arquivo.readFully(dados);
                if (lapide == ' ') {
                    Voo voo = new Voo();
                    voo.fromByteArray(dados);
                    if (voo.getId() == id) return new Slot(posicao, tamanho, dados);
                }
            }
        }
        throw new AssertionError("Voo de teste ausente: " + id);
    }

    private static void truncarExtensaoFinal(Path caminho, int id) {
        try (RandomAccessFile arquivo = new RandomAccessFile(caminho.toFile(), "rw")) {
            Slot slot = lerSlot(caminho, id);
            int tamanhoNovo = comprimentoBase(slot.dados()) + 4;
            if (slot.posicao() + 3L + slot.tamanho() != arquivo.length()) {
                throw new AssertionError("O voo testado deve estar no fim do arquivo");
            }
            arquivo.seek(slot.posicao() + 1);
            arquivo.writeShort(tamanhoNovo);
            arquivo.setLength(slot.posicao() + 3L + tamanhoNovo);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static void invalidarMarcador(Path caminho, int id) {
        try (RandomAccessFile arquivo = new RandomAccessFile(caminho.toFile(), "rw")) {
            Slot slot = lerSlot(caminho, id);
            arquivo.seek(slot.posicao() + 3L + comprimentoBase(slot.dados()));
            arquivo.writeByte(0);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static Path variar(Path backups, Path original, String nome, Consumer<Path> alterar)
            throws Exception {
        Path pasta = Files.createDirectory(RAIZ.resolve("origem-" + nome));
        BackupService.extrairValidado(original, pasta);
        alterar.accept(pasta);
        Path destino = backups.resolve(nome + ".avb");
        BackupService.gerar(pasta, destino);
        return destino;
    }

    private static void rejeitar(GerenciadorBase base, Path backup, int idCliente, int idVoo)
            throws Exception {
        Map<String, byte[]> antes = capturarDados();
        boolean rejeitado = false;
        try {
            base.restaurarBackup(backup);
        } catch (IOException e) {
            rejeitado = e.getMessage().contains("antes de alterar a base ativa")
                    && e.getMessage().contains("voos.db");
        }
        conferir(rejeitado, "Extensão inválida deve ser rejeitada antes da troca: " + backup);
        Map<String, byte[]> depois = capturarDados();
        conferir(antes.keySet().equals(depois.keySet()), "Arquivos ativos alterados após rejeição");
        for (String nome : antes.keySet()) {
            conferir(Arrays.equals(antes.get(nome), depois.get(nome)), "Bytes alterados em " + nome);
        }
        conferir(base.getServico().buscarCliente(idCliente) != null
                && base.getServico().buscarVoo(idVoo) != null,
                "O serviço deve permanecer utilizável após rejeição");
    }

    private static Map<String, byte[]> capturarDados() throws IOException {
        Map<String, byte[]> arquivos = new HashMap<>();
        try (Stream<Path> caminhos = Files.walk(DADOS)) {
            for (Path caminho : caminhos.filter(Files::isRegularFile).toList()) {
                arquivos.put(DADOS.relativize(caminho).toString(), Files.readAllBytes(caminho));
            }
        }
        return arquivos;
    }

    private static void excluirAssociacoes(Path pasta) {
        if (!pasta.startsWith(RAIZ) || !pasta.getFileName().toString().equals("associacoes")) {
            throw new IllegalArgumentException("Pasta temporária inesperada");
        }
        try (Stream<Path> caminhos = Files.walk(pasta)) {
            for (Path caminho : caminhos.sorted((a, b) -> b.compareTo(a)).toList()) Files.delete(caminho);
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static void conferir(boolean condicao, String mensagem) {
        verificacoes++;
        if (!condicao) throw new AssertionError(mensagem);
    }
}
