import java.util.Locale;

public final class KMP {

    private KMP() {}

    public static boolean contemIgnoreCase(String texto, String padrao) {
        if (texto == null || padrao == null) return false;

        String textoNormalizado = texto.toLowerCase(Locale.ROOT);
        String padraoNormalizado = padrao.toLowerCase(Locale.ROOT);
        if (padraoNormalizado.isEmpty()) return true;

        int[] lps = construirLps(padraoNormalizado);
        int indiceTexto = 0;
        int indicePadrao = 0;

        while (indiceTexto < textoNormalizado.length()) {
            if (textoNormalizado.charAt(indiceTexto) == padraoNormalizado.charAt(indicePadrao)) {
                indiceTexto++;
                indicePadrao++;
                if (indicePadrao == padraoNormalizado.length()) return true;
            } else if (indicePadrao > 0) {
                indicePadrao = lps[indicePadrao - 1];
            } else {
                indiceTexto++;
            }
        }
        return false;
    }

    public static int[] construirLps(String padrao) {
        if (padrao == null) throw new IllegalArgumentException("O padrão não pode ser nulo.");

        int[] lps = new int[padrao.length()];
        int comprimentoPrefixo = 0;
        int indice = 1;
        while (indice < padrao.length()) {
            if (padrao.charAt(indice) == padrao.charAt(comprimentoPrefixo)) {
                lps[indice++] = ++comprimentoPrefixo;
            } else if (comprimentoPrefixo > 0) {
                comprimentoPrefixo = lps[comprimentoPrefixo - 1];
            } else {
                lps[indice++] = 0;
            }
        }
        return lps;
    }
}
