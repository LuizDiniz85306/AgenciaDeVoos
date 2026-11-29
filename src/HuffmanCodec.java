import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.zip.CRC32;

public final class HuffmanCodec {

    private static final int QUANTIDADE_SIMBOLOS = 256;

    public record Contagem(long tamanho, int crc32, long[] frequencias) {
        public Contagem {
            frequencias = frequencias.clone();
        }

        @Override
        public long[] frequencias() {
            return frequencias.clone();
        }
    }

    public record ResultadoCodificacao(long bits, long tamanho, int crc32) { }

    private static final class No {
        final int simbolo;
        final long frequencia;
        final int menorSimbolo;
        final No esquerda;
        final No direita;

        No(int simbolo, long frequencia) {
            this.simbolo = simbolo;
            this.frequencia = frequencia;
            this.menorSimbolo = simbolo;
            this.esquerda = null;
            this.direita = null;
        }

        No(No esquerda, No direita) throws IOException {
            simbolo = -1;
            try {
                frequencia = Math.addExact(esquerda.frequencia, direita.frequencia);
            } catch (ArithmeticException e) {
                throw new IOException("Frequências Huffman excedem o limite suportado.", e);
            }
            menorSimbolo = Math.min(esquerda.menorSimbolo, direita.menorSimbolo);
            this.esquerda = esquerda;
            this.direita = direita;
        }

        boolean folha() {
            return simbolo >= 0;
        }
    }

    private static final class EscritorBits {
        private final OutputStream saida;
        private int byteAtual;
        private int bitsNoByte;
        private long bitsEscritos;

        EscritorBits(OutputStream saida) {
            this.saida = saida;
        }

        void escrever(int bit) throws IOException {
            byteAtual = (byteAtual << 1) | bit;
            bitsNoByte++;
            bitsEscritos++;
            if (bitsNoByte == 8) {
                saida.write(byteAtual);
                byteAtual = 0;
                bitsNoByte = 0;
            }
        }

        long terminar() throws IOException {
            if (bitsNoByte > 0) {
                saida.write(byteAtual << (8 - bitsNoByte));
            }
            return bitsEscritos;
        }
    }

    private static final class LeitorBits {
        private final InputStream entrada;
        private final long limite;
        private long bitsLidos;
        private int byteAtual;
        private int restantes;

        LeitorBits(InputStream entrada, long limite) {
            this.entrada = entrada;
            this.limite = limite;
        }

        int ler() throws IOException {
            if (bitsLidos == limite) {
                throw new IOException("O conteúdo Huffman terminou antes dos bytes esperados.");
            }
            if (restantes == 0) {
                byteAtual = entrada.read();
                if (byteAtual < 0) {
                    throw new IOException("O arquivo de backup foi truncado no conteúdo Huffman.");
                }
                restantes = 8;
            }
            int bit = (byteAtual >> (restantes - 1)) & 1;
            restantes--;
            bitsLidos++;
            return bit;
        }

        void conferirFim() throws IOException {
            if (bitsLidos != limite) {
                throw new IOException("O conteúdo Huffman possui bits excedentes ou incompletos.");
            }
            if (restantes > 0 && (byteAtual & ((1 << restantes) - 1)) != 0) {
                throw new IOException("O preenchimento final do conteúdo Huffman é inválido.");
            }
        }
    }

    private HuffmanCodec() { }

    public static Contagem contarFrequencias(Path arquivo) throws IOException {
        long[] frequencias = new long[QUANTIDADE_SIMBOLOS];
        CRC32 checksum = new CRC32();
        long tamanho = 0;
        byte[] bloco = new byte[8192];
        try (InputStream entrada = Files.newInputStream(arquivo)) {
            int lidos;
            while ((lidos = entrada.read(bloco)) != -1) {
                tamanho = somaExata(tamanho, lidos);
                checksum.update(bloco, 0, lidos);
                for (int i = 0; i < lidos; i++) {
                    frequencias[bloco[i] & 0xFF]++;
                }
            }
        }
        return new Contagem(tamanho, (int) checksum.getValue(), frequencias);
    }

    public static long calcularQuantidadeBits(long[] frequencias) throws IOException {
        String[] codigos = construirCodigos(construirArvore(frequencias));
        long bits = 0;
        try {
            for (int simbolo = 0; simbolo < QUANTIDADE_SIMBOLOS; simbolo++) {
                if (frequencias[simbolo] > 0) {
                    bits = Math.addExact(bits, Math.multiplyExact(
                            frequencias[simbolo], codigos[simbolo].length()));
                }
            }
        } catch (ArithmeticException e) {
            throw new IOException("O conteúdo é grande demais para o formato de backup.", e);
        }
        return bits;
    }

    public static ResultadoCodificacao codificar(Path arquivo, long[] frequencias, OutputStream saida)
            throws IOException {
        String[] codigos = construirCodigos(construirArvore(frequencias));
        EscritorBits escritor = new EscritorBits(saida);
        CRC32 checksum = new CRC32();
        long tamanho = 0;
        byte[] bloco = new byte[8192];
        try (InputStream entrada = Files.newInputStream(arquivo)) {
            int lidos;
            while ((lidos = entrada.read(bloco)) != -1) {
                tamanho = somaExata(tamanho, lidos);
                checksum.update(bloco, 0, lidos);
                for (int i = 0; i < lidos; i++) {
                    String codigo = codigos[bloco[i] & 0xFF];
                    if (codigo == null) {
                        throw new IOException("O arquivo mudou durante a geração do backup.");
                    }
                    for (int j = 0; j < codigo.length(); j++) {
                        escritor.escrever(codigo.charAt(j) - '0');
                    }
                }
            }
        }
        return new ResultadoCodificacao(escritor.terminar(), tamanho, (int) checksum.getValue());
    }

    public static int decodificar(InputStream entrada, long[] frequencias, long tamanho,
                                 long quantidadeBits, OutputStream saida) throws IOException {
        No raiz = construirArvore(frequencias);
        long tamanhoDeclarado = 0;
        for (long frequencia : frequencias) {
            tamanhoDeclarado = somaExata(tamanhoDeclarado, frequencia);
        }
        if (tamanho < 0 || tamanhoDeclarado != tamanho
                || calcularQuantidadeBits(frequencias) != quantidadeBits) {
            throw new IOException("Metadados Huffman inconsistentes no backup.");
        }

        LeitorBits leitor = new LeitorBits(entrada, quantidadeBits);
        CRC32 checksum = new CRC32();
        long[] observadas = new long[QUANTIDADE_SIMBOLOS];
        byte[] bloco = new byte[8192];
        int noBloco = 0;
        for (long i = 0; i < tamanho; i++) {
            No no = raiz;
            if (no == null) throw new IOException("Árvore Huffman ausente para arquivo não vazio.");
            if (no.folha()) {
                if (leitor.ler() != 0) {
                    throw new IOException("Código Huffman inválido para símbolo único.");
                }
            } else {
                while (!no.folha()) {
                    no = leitor.ler() == 0 ? no.esquerda : no.direita;
                    if (no == null) throw new IOException("Código Huffman inválido.");
                }
            }
            observadas[no.simbolo]++;
            bloco[noBloco++] = (byte) no.simbolo;
            if (noBloco == bloco.length) {
                saida.write(bloco, 0, noBloco);
                checksum.update(bloco, 0, noBloco);
                noBloco = 0;
            }
        }
        if (noBloco > 0) {
            saida.write(bloco, 0, noBloco);
            checksum.update(bloco, 0, noBloco);
        }
        leitor.conferirFim();
        if (!Arrays.equals(frequencias, observadas)) {
            throw new IOException("Frequências decodificadas não conferem com o backup.");
        }
        return (int) checksum.getValue();
    }

    private static No construirArvore(long[] frequencias) throws IOException {
        if (frequencias == null || frequencias.length != QUANTIDADE_SIMBOLOS) {
            throw new IOException("Tabela de frequências Huffman inválida.");
        }
        PriorityQueue<No> fila = new PriorityQueue<>(Comparator
                .comparingLong((No no) -> no.frequencia)
                .thenComparingInt(no -> no.menorSimbolo));
        for (int i = 0; i < frequencias.length; i++) {
            if (frequencias[i] < 0) throw new IOException("Frequência Huffman negativa.");
            if (frequencias[i] > 0) fila.add(new No(i, frequencias[i]));
        }
        if (fila.isEmpty()) return null;
        while (fila.size() > 1) {
            No esquerda = fila.remove();
            No direita = fila.remove();
            fila.add(new No(esquerda, direita));
        }
        return fila.remove();
    }

    private static String[] construirCodigos(No raiz) {
        String[] codigos = new String[QUANTIDADE_SIMBOLOS];
        if (raiz != null) preencherCodigos(raiz, new StringBuilder(), codigos);
        return codigos;
    }

    private static void preencherCodigos(No no, StringBuilder caminho, String[] codigos) {
        if (no.folha()) {
            codigos[no.simbolo] = caminho.length() == 0 ? "0" : caminho.toString();
            return;
        }
        caminho.append('0');
        preencherCodigos(no.esquerda, caminho, codigos);
        caminho.setCharAt(caminho.length() - 1, '1');
        preencherCodigos(no.direita, caminho, codigos);
        caminho.setLength(caminho.length() - 1);
    }

    private static long somaExata(long a, long b) throws IOException {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException e) {
            throw new IOException("Tamanho de arquivo excede o limite suportado.", e);
        }
    }
}
