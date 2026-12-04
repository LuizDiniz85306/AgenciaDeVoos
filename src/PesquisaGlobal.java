import java.util.ArrayList;
import java.util.List;

public final class PesquisaGlobal {
    public enum Tipo { CLIENTE, VOO }
    public record Resultado(Tipo tipo, int id, String descricao, String campos) {
        @Override public String toString() {
            return tipo + "  •  " + descricao + "  •  " + campos;
        }
    }

    private PesquisaGlobal() {}

    public static List<Resultado> buscar(AgenciaService servico, String termo) {
        String padrao = termo == null ? "" : termo.trim();
        if (padrao.isEmpty()) throw new IllegalArgumentException("Digite um termo para pesquisar.");
        List<Resultado> encontrados = new ArrayList<>();
        for (Cliente cliente : servico.listarClientes()) {
            if (KMP.contemIgnoreCase(cliente.getNome(), padrao)) {
                encontrados.add(new Resultado(Tipo.CLIENTE, cliente.getId(),
                        cliente.getNome() + " (ID " + cliente.getId() + ")", "nome"));
            }
        }
        for (Voo voo : servico.listarVoos()) {
            List<String> campos = new ArrayList<>();
            if (KMP.contemIgnoreCase(voo.getCodigo(), padrao)) campos.add("código");
            if (KMP.contemIgnoreCase(voo.getOrigem(), padrao)) campos.add("origem");
            if (KMP.contemIgnoreCase(voo.getDestino(), padrao)) campos.add("destino");
            if (!campos.isEmpty()) {
                encontrados.add(new Resultado(Tipo.VOO, voo.getId(),
                        voo.getCodigo() + " — " + voo.getOrigem() + " → " + voo.getDestino()
                                + " (ID " + voo.getId() + ")",
                        String.join(", ", campos)));
            }
        }
        return encontrados;
    }

    public static String detalhes(AgenciaService servico, Resultado resultado) {
        if (resultado.tipo() == Tipo.CLIENTE) {
            Cliente cliente = servico.buscarCliente(resultado.id());
            if (cliente == null) return "Este cliente não está mais cadastrado.";
            StringBuilder texto = new StringBuilder("Cliente: ").append(cliente.getNome())
                    .append("\nID: ").append(cliente.getId())
                    .append("\nCPF: ").append(cliente.getCpf())
                    .append("\nTelefone: ").append(cliente.getTelefone())
                    .append("\nE-mail: ").append(cliente.getEmail())
                    .append("\n\nVoos com check-in:\n");
            List<Voo> voos = servico.listarVoosDoCliente(cliente.getId());
            if (voos.isEmpty()) texto.append("Nenhum voo associado");
            for (Voo voo : voos) {
                texto.append("• ").append(voo.getCodigo()).append(" — ")
                        .append(voo.getOrigem()).append(" → ").append(voo.getDestino())
                        .append(" — ").append(voo.getData()).append(" ").append(voo.getHorario())
                        .append("\n");
            }
            return texto.toString();
        }
        Voo voo = servico.buscarVoo(resultado.id());
        if (voo == null) return "Este voo não está mais cadastrado.";
        StringBuilder texto = new StringBuilder("Voo: ").append(voo.getCodigo())
                .append("\nID: ").append(voo.getId())
                .append("\nOrigem: ").append(voo.getOrigem())
                .append("\nDestino: ").append(voo.getDestino())
                .append("\nData: ").append(voo.getData())
                .append("\nHorário: ").append(voo.getHorario())
                .append("\nValor: R$ ").append(voo.getValor())
                .append("\nStatus: ").append(voo.getStatus())
                .append("\n\nPassageiros com check-in:\n");
        List<Cliente> clientes = servico.listarClientesDoVoo(voo.getId());
        if (clientes.isEmpty()) texto.append("Nenhum passageiro com check-in");
        for (Cliente cliente : clientes) {
            texto.append("• ").append(cliente.getNome())
                    .append(" (ID ").append(cliente.getId()).append(")\n");
        }
        return texto.toString();
    }
}
