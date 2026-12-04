import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Confere uma base extraída sem abrir os DAOs nem criar arquivos. */
final class ValidadorBase {
    private static final int CABECALHO_REGISTROS = 12;

    private ValidadorBase() { }

    static void validar(Path raiz) throws IOException {
        if (!Files.isDirectory(raiz, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("A pasta de dados do backup está ausente.");
        }
        Path pastaAssociacoes = raiz.resolve("associacoes");
        Path marcador = pastaAssociacoes.resolve("migracao_fase_iii_v1.done");
        boolean migrada = Files.exists(marcador, LinkOption.NOFOLLOW_LINKS);
        boolean faseIII = Files.exists(pastaAssociacoes, LinkOption.NOFOLLOW_LINKS);

        Set<Integer> clientes = validarRegistros(raiz.resolve("clientes/clientes.db"), false, null);
        Set<Integer> fksLegadas = new HashSet<>();
        Set<Integer> voos = validarRegistros(raiz.resolve("voos/voos.db"), true, fksLegadas);

        if (faseIII) {
            if (!Files.isDirectory(pastaAssociacoes, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("A pasta associacoes do backup é inválida.");
            }
            ClienteVooDAO.validarArquivo(pastaAssociacoes.resolve("clientes_voos.db"), clientes, voos);
            if (!migrada) {
                throw new IOException("Arquivo essencial ausente: migracao_fase_iii_v1.done");
            }
            AgenciaService.validarMarcadorMigracao(raiz);
        }
        Path legado = raiz.resolve("voos_clientes/voos_clientes.db");
        if (Files.exists(legado, LinkOption.NOFOLLOW_LINKS)) {
            validarArquivoLegado(legado);
        }
        if (Files.exists(raiz.resolve("voos_clientes"), LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(legado, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Arquivo legado ausente: voos_clientes/voos_clientes.db");
        }
        // Sem a pasta N:N, uma base com cadastros precisa trazer evidência do formato antigo.
        // Isso impede aceitar uma base atual da qual as associações foram removidas.
        if (!faseIII && !Files.isRegularFile(legado, LinkOption.NOFOLLOW_LINKS)
                && fksLegadas.isEmpty() && (!clientes.isEmpty() || !voos.isEmpty())) {
            throw new IOException("Arquivo essencial ausente: associacoes/clientes_voos.db. "
                    + "Uma base antiga sem esse arquivo precisa conter vínculos legados identificáveis.");
        }
        validarTiposDeIndices(raiz);
    }

    private static Set<Integer> validarRegistros(Path caminho, boolean voo,
                                                Set<Integer> fksLegadas)
            throws IOException {
        if (!Files.isRegularFile(caminho, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Arquivo essencial ausente: " + caminho.getFileName());
        }
        Set<Integer> ativos = new HashSet<>();
        Map<Long, Integer> excluidos = new HashMap<>();
        try (RandomAccessFile arquivo = new RandomAccessFile(caminho.toFile(), "r")) {
            if (arquivo.length() < CABECALHO_REGISTROS) {
                throw new IOException("Cabeçalho incompleto em " + caminho.getFileName());
            }
            int ultimoId = arquivo.readInt();
            long primeiroLivre = arquivo.readLong();
            if (ultimoId < 0) throw new IOException("Último ID inválido em " + caminho.getFileName());
            while (arquivo.getFilePointer() < arquivo.length()) {
                long posicao = arquivo.getFilePointer();
                if (arquivo.length() - posicao < 3) {
                    throw new IOException("Registro incompleto em " + caminho.getFileName());
                }
                int lapide = arquivo.readUnsignedByte();
                int tamanho = arquivo.readShort();
                if ((lapide != ' ' && lapide != '*') || tamanho < 0
                        || tamanho > arquivo.length() - arquivo.getFilePointer()) {
                    throw new IOException("Registro ou lápide inválida em " + caminho.getFileName());
                }
                byte[] dados = new byte[tamanho];
                arquivo.readFully(dados);
                if (lapide == '*') {
                    excluidos.put(posicao, tamanho);
                    continue;
                }
                int id;
                try {
                    if (voo) {
                        Voo registro = new Voo();
                        registro.fromByteArray(dados);
                        validarFormatoVoo(dados);
                        if (registro.getIdCliente() > 0) fksLegadas.add(registro.getIdCliente());
                        id = registro.getId();
                    } else {
                        Cliente registro = new Cliente();
                        registro.fromByteArray(dados);
                        id = registro.getId();
                    }
                } catch (IOException | RuntimeException e) {
                    throw new IOException("Registro ativo inválido em " + caminho.getFileName()
                            + " na posição " + posicao, e);
                }
                if (id <= 0 || id > ultimoId || !ativos.add(id)) {
                    throw new IOException("ID ativo inválido ou duplicado em " + caminho.getFileName());
                }
            }
            Set<Long> visitados = new HashSet<>();
            long livre = primeiroLivre;
            while (livre != -1) {
                Integer tamanho = excluidos.get(livre);
                if (tamanho == null || tamanho < Long.BYTES || !visitados.add(livre)) {
                    throw new IOException("Lista de espaços livres inválida em " + caminho.getFileName());
                }
                arquivo.seek(livre + 3);
                livre = arquivo.readLong();
            }
        }
        return ativos;
    }

    private static void validarFormatoVoo(byte[] dados) throws IOException {
        try (DataInputStream entrada = new DataInputStream(new ByteArrayInputStream(dados))) {
            entrada.readInt();
            for (int i = 0; i < 7; i++) entrada.readUTF();
            int restantes = entrada.available();
            if (restantes == 0) return; // Registro anterior à extensão de FK.
            if (restantes < Integer.BYTES * 2) {
                throw new IOException("Extensão de FK incompleta no registro de voo.");
            }
            if (entrada.readInt() != Voo.MARCADOR_FK) {
                throw new IOException("Marcador da extensão de FK inválido no registro de voo.");
            }
            int idCliente = entrada.readInt();
            if (idCliente == 0 || idCliente < -1) {
                throw new IOException("ID de cliente inválido na extensão de FK do voo.");
            }
            // O slot pode ser maior que o payload após update ou reuso de espaço excluído.
        }
    }

    private static void validarArquivoLegado(Path caminho) throws IOException {
        if (!Files.isRegularFile(caminho, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Arquivo legado inválido: " + caminho.getFileName());
        }
        try (RandomAccessFile arquivo = new RandomAccessFile(caminho.toFile(), "r")) {
            if (arquivo.length() < CABECALHO_REGISTROS) {
                throw new IOException("Cabeçalho incompleto em " + caminho.getFileName());
            }
            arquivo.seek(CABECALHO_REGISTROS);
            while (arquivo.getFilePointer() < arquivo.length()) {
                if (arquivo.length() - arquivo.getFilePointer() < 3) {
                    throw new IOException("Registro legado incompleto.");
                }
                int lapide = arquivo.readUnsignedByte();
                int tamanho = arquivo.readShort();
                if ((lapide != ' ' && lapide != '*') || tamanho < 0
                        || tamanho > arquivo.length() - arquivo.getFilePointer()) {
                    throw new IOException("Registro legado inválido.");
                }
                byte[] dados = new byte[tamanho];
                arquivo.readFully(dados);
                if (lapide == ' ') {
                    try (DataInputStream entrada = new DataInputStream(new ByteArrayInputStream(dados))) {
                        entrada.readInt();
                        entrada.readInt();
                        entrada.readUTF();
                    }
                }
            }
        }
    }

    private static void validarTiposDeIndices(Path raiz) throws IOException {
        String[] caminhos = {
            "clientes/clientes.db.hash.dir.db", "clientes/clientes.db.hash.buckets.db",
            "voos/voos.db.hash.dir.db", "voos/voos.db.hash.buckets.db",
            "associacoes/clientes_voos.cliente.bplus.db",
            "associacoes/clientes_voos.voo.bplus.db"
        };
        for (String nome : caminhos) {
            Path caminho = raiz.resolve(nome);
            if (Files.exists(caminho, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(caminho, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Índice inválido: " + nome);
            }
        }
    }
}
