import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

public final class BackupService {

    private static final long IDENTIFICADOR = 0x4147564842463031L;
    private static final int VERSAO = 1;
    private static final int FIM = 0x46494D31;
    private static final int TIPO_DIRETORIO = 1;
    private static final int TIPO_ARQUIVO = 2;
    private static final int MAX_ENTRADAS = 1_000_000;
    private static final int MAX_CAMINHO_BYTES = 65_535;
    private static final int TAMANHO_RESUMO = 32;

    public record ResultadoBackup(long tamanhoOriginalBytes, long tamanhoBackupBytes,
                                  double reducaoPercentual) { }

    private record Entrada(Path origem, String caminho, boolean diretorio,
                           HuffmanCodec.Contagem contagem, long bits) { }

    private BackupService() { }

    public static ResultadoBackup gerar(Path pastaDados, Path destino) throws IOException {
        if (pastaDados == null || destino == null) {
            throw new IllegalArgumentException("Informe a pasta de dados e o destino do backup.");
        }
        Path raiz = pastaDados.toRealPath();
        if (!Files.isDirectory(raiz, LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(pastaDados)) {
            throw new IOException("A pasta de dados é inválida ou é um link simbólico.");
        }
        Path destinoAbsoluto = destino.toAbsolutePath().normalize();
        Path pastaDestino = destinoAbsoluto.getParent();
        if (pastaDestino == null || !Files.isDirectory(pastaDestino)) {
            throw new IOException("Selecione uma pasta existente para salvar o backup.");
        }
        Path pastaDestinoReal = pastaDestino.toRealPath();
        Path destinoReal = pastaDestinoReal.resolve(destinoAbsoluto.getFileName());
        if (destinoReal.startsWith(raiz)) {
            throw new IOException("O backup não pode ser salvo dentro da pasta de dados.");
        }
        if (Files.isSymbolicLink(destinoAbsoluto)
                || Files.isDirectory(destinoAbsoluto, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("O destino não pode ser um link simbólico nem uma pasta.");
        }

        List<Entrada> entradas = listarEntradas(raiz);
        long tamanhoOriginal = 0;
        for (Entrada entrada : entradas) {
            if (!entrada.diretorio()) {
                tamanhoOriginal = somaExata(tamanhoOriginal, entrada.contagem().tamanho());
            }
        }

        Path temporario = Files.createTempFile(pastaDestinoReal, ".agencia-backup-", ".tmp");
        try {
            MessageDigest resumo = novoResumo();
            try (OutputStream arquivo = Files.newOutputStream(temporario,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                 BufferedOutputStream buffer = new BufferedOutputStream(arquivo);
                 DigestOutputStream digerido = new DigestOutputStream(buffer, resumo);
                 DataOutputStream saida = new DataOutputStream(digerido)) {
                saida.writeLong(IDENTIFICADOR);
                saida.writeInt(VERSAO);
                saida.writeInt(entradas.size());
                for (Entrada entrada : entradas) {
                    saida.writeByte(entrada.diretorio() ? TIPO_DIRETORIO : TIPO_ARQUIVO);
                    escreverCaminho(saida, entrada.caminho());
                    if (entrada.diretorio()) continue;
                    HuffmanCodec.Contagem contagem = entrada.contagem();
                    saida.writeLong(contagem.tamanho());
                    saida.writeInt(contagem.crc32());
                    long[] frequencias = contagem.frequencias();
                    int simbolos = 0;
                    for (long frequencia : frequencias) if (frequencia != 0) simbolos++;
                    saida.writeShort(simbolos);
                    for (int simbolo = 0; simbolo < frequencias.length; simbolo++) {
                        if (frequencias[simbolo] != 0) {
                            saida.writeByte(simbolo);
                            saida.writeLong(frequencias[simbolo]);
                        }
                    }
                    saida.writeLong(entrada.bits());
                    HuffmanCodec.ResultadoCodificacao codificado = HuffmanCodec.codificar(
                            entrada.origem(), frequencias, saida);
                    if (codificado.bits() != entrada.bits()
                            || codificado.tamanho() != contagem.tamanho()
                            || codificado.crc32() != contagem.crc32()) {
                        throw new IOException("Um arquivo de dados mudou durante a geração do backup: "
                                + entrada.caminho());
                    }
                }
                saida.flush();
                byte[] hash = resumo.digest();
                digerido.on(false);
                saida.writeInt(FIM);
                saida.write(hash);
                saida.flush();
            }
            try (var canal = java.nio.channels.FileChannel.open(temporario, StandardOpenOption.WRITE)) {
                canal.force(true);
            }
            try {
                Files.move(temporario, destinoReal, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                throw new IOException("O destino não permite substituir o backup de forma atômica.", e);
            }
            long tamanhoBackup = Files.size(destinoReal);
            double reducao = tamanhoOriginal == 0 ? 0.0
                    : (1.0 - (double) tamanhoBackup / tamanhoOriginal) * 100.0;
            return new ResultadoBackup(tamanhoOriginal, tamanhoBackup, reducao);
        } finally {
            Files.deleteIfExists(temporario);
        }
    }

    public static void extrairValidado(Path backup, Path pastaDestino) throws IOException {
        if (backup == null || pastaDestino == null) {
            throw new IllegalArgumentException("Informe o backup e uma pasta temporária para extração.");
        }
        if (!Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("O arquivo de backup não existe ou não é um arquivo regular.");
        }
        Files.createDirectories(pastaDestino);
        Path raiz = pastaDestino.toRealPath();
        if (Files.isSymbolicLink(pastaDestino)) {
            throw new IOException("A pasta temporária não pode ser um link simbólico.");
        }
        try (Stream<Path> conteudo = Files.list(raiz)) {
            if (conteudo.findAny().isPresent()) {
                throw new IOException("A pasta temporária de extração deve estar vazia.");
            }
        }

        MessageDigest resumo = novoResumo();
        Set<String> vistos = new HashSet<>();
        try (InputStream arquivo = Files.newInputStream(backup);
             BufferedInputStream buffer = new BufferedInputStream(arquivo);
             DigestInputStream digerido = new DigestInputStream(buffer, resumo);
             DataInputStream entrada = new DataInputStream(digerido)) {
            if (entrada.readLong() != IDENTIFICADOR || entrada.readInt() != VERSAO) {
                throw new IOException("O arquivo não está no formato de backup da agência.");
            }
            int quantidade = entrada.readInt();
            if (quantidade < 0 || quantidade > MAX_ENTRADAS) {
                throw new IOException("Quantidade de entradas inválida no backup.");
            }
            for (int i = 0; i < quantidade; i++) {
                int tipo = entrada.readUnsignedByte();
                if (tipo != TIPO_DIRETORIO && tipo != TIPO_ARQUIVO) {
                    throw new IOException("Tipo de entrada inválido no backup.");
                }
                String caminho = lerCaminho(entrada);
                String chave = caminho.toLowerCase(Locale.ROOT);
                if (!vistos.add(chave)) {
                    throw new IOException("O backup contém caminhos duplicados.");
                }
                Path destino = raiz.resolve(caminho.replace('/', java.io.File.separatorChar))
                        .normalize();
                if (!destino.startsWith(raiz) || destino.equals(raiz)) {
                    throw new IOException("O backup contém caminho fora da pasta de restauração.");
                }
                if (tipo == TIPO_DIRETORIO) {
                    Files.createDirectories(destino);
                    continue;
                }

                long tamanho = entrada.readLong();
                int crcEsperado = entrada.readInt();
                int simbolos = entrada.readUnsignedShort();
                if (tamanho < 0 || simbolos > 256) {
                    throw new IOException("Metadados de arquivo inválidos no backup.");
                }
                long[] frequencias = new long[256];
                int anterior = -1;
                long totalFrequencias = 0;
                for (int j = 0; j < simbolos; j++) {
                    int simbolo = entrada.readUnsignedByte();
                    long frequencia = entrada.readLong();
                    if (simbolo <= anterior || frequencia <= 0) {
                        throw new IOException("Tabela de frequências inválida no backup.");
                    }
                    anterior = simbolo;
                    frequencias[simbolo] = frequencia;
                    totalFrequencias = somaExata(totalFrequencias, frequencia);
                }
                long bits = entrada.readLong();
                if (totalFrequencias != tamanho || bits < 0
                        || HuffmanCodec.calcularQuantidadeBits(frequencias) != bits) {
                    throw new IOException("Metadados Huffman inconsistentes no backup.");
                }
                Path pai = destino.getParent();
                Files.createDirectories(pai);
                try (OutputStream saida = new BufferedOutputStream(Files.newOutputStream(destino,
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE))) {
                    int crcObtido = HuffmanCodec.decodificar(entrada, frequencias,
                            tamanho, bits, saida);
                    if (crcObtido != crcEsperado) {
                        throw new IOException("O conteúdo de " + caminho + " está corrompido.");
                    }
                }
                if (Files.size(destino) != tamanho) {
                    throw new IOException("O tamanho restaurado não confere para " + caminho + ".");
                }
            }
            digerido.on(false);
            if (entrada.readInt() != FIM) {
                throw new IOException("O fechamento do arquivo de backup é inválido.");
            }
            byte[] hashEsperado = entrada.readNBytes(TAMANHO_RESUMO);
            if (hashEsperado.length != TAMANHO_RESUMO || entrada.read() != -1
                    || !Arrays.equals(hashEsperado, resumo.digest())) {
                throw new IOException("O arquivo de backup está truncado, alterado ou contém dados excedentes.");
            }
        } catch (java.io.EOFException e) {
            throw new IOException("O arquivo de backup está truncado.", e);
        }
    }

    private static List<Entrada> listarEntradas(Path raiz) throws IOException {
        List<Path> caminhos;
        try (Stream<Path> stream = Files.walk(raiz)) {
            caminhos = stream.filter(caminho -> !caminho.equals(raiz))
                    .sorted(Comparator.comparing(caminho -> raiz.relativize(caminho).toString()))
                    .toList();
        }
        if (caminhos.size() > MAX_ENTRADAS) {
            throw new IOException("A pasta de dados contém entradas demais para o formato de backup.");
        }
        List<Entrada> entradas = new ArrayList<>(caminhos.size());
        for (Path caminho : caminhos) {
            BasicFileAttributes atributos = Files.readAttributes(caminho,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (atributos.isSymbolicLink() || atributos.isOther()
                    || (!atributos.isDirectory() && !atributos.isRegularFile())) {
                throw new IOException("Links e arquivos especiais não são aceitos na pasta de dados: "
                        + caminho);
            }
            String relativo = raiz.relativize(caminho).toString().replace('\\', '/');
            validarCaminho(relativo);
            if (atributos.isDirectory()) {
                entradas.add(new Entrada(caminho, relativo, true, null, 0));
            } else {
                HuffmanCodec.Contagem contagem = HuffmanCodec.contarFrequencias(caminho);
                long bits = HuffmanCodec.calcularQuantidadeBits(contagem.frequencias());
                entradas.add(new Entrada(caminho, relativo, false, contagem, bits));
            }
        }
        return entradas;
    }

    private static void escreverCaminho(DataOutputStream saida, String caminho) throws IOException {
        validarCaminho(caminho);
        byte[] bytes;
        try {
            ByteBuffer buffer = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(java.nio.CharBuffer.wrap(caminho));
            bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
        } catch (CharacterCodingException e) {
            throw new IOException("Nome de arquivo não pode ser codificado em UTF-8.", e);
        }
        if (bytes.length > MAX_CAMINHO_BYTES) {
            throw new IOException("Caminho de arquivo longo demais para o backup.");
        }
        saida.writeInt(bytes.length);
        saida.write(bytes);
    }

    private static String lerCaminho(DataInputStream entrada) throws IOException {
        int tamanho = entrada.readInt();
        if (tamanho <= 0 || tamanho > MAX_CAMINHO_BYTES) {
            throw new IOException("Caminho inválido no arquivo de backup.");
        }
        byte[] bytes = entrada.readNBytes(tamanho);
        if (bytes.length != tamanho) throw new IOException("O arquivo de backup está truncado.");
        try {
            String caminho = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
            validarCaminho(caminho);
            return caminho;
        } catch (CharacterCodingException e) {
            throw new IOException("Caminho UTF-8 inválido no arquivo de backup.", e);
        }
    }

    private static void validarCaminho(String caminho) throws IOException {
        if (caminho == null || caminho.isEmpty() || caminho.startsWith("/")
                || caminho.endsWith("/") || caminho.indexOf('\\') >= 0
                || caminho.indexOf(':') >= 0 || caminho.indexOf('\0') >= 0) {
            throw new IOException("O backup contém um caminho inseguro.");
        }
        for (String parte : caminho.split("/", -1)) {
            if (parte.isEmpty() || parte.equals(".") || parte.equals("..")) {
                throw new IOException("O backup contém um caminho inseguro.");
            }
        }
    }

    private static MessageDigest novoResumo() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 não está disponível nesta instalação Java.", e);
        }
    }

    private static long somaExata(long a, long b) throws IOException {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException e) {
            throw new IOException("Tamanho de dados excede o limite suportado.", e);
        }
    }
}
