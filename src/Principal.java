import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public class Principal {

    private static final Color COR_FUNDO = Tema.FUNDO;
    private static final Color COR_PRIMARIA = Tema.PRIMARIA;
    private static final Color COR_SECUNDARIA = Tema.CABECALHO;
    private static final Color COR_TEXTO = Tema.TEXTO;
    private static final Color COR_MUTED = Tema.TEXTO_SECUNDARIO;

    private GerenciadorBase gerenciador;
    private JFrame framePrincipal;

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {}

        Tema.aplicar();

        SwingUtilities.invokeLater(Principal::iniciarAplicacao);
    }

    private static void iniciarAplicacao() {
        Principal aplicacao = new Principal();
        try {
            aplicacao.iniciar();
        } catch (RuntimeException e) {
            if (aplicacao.gerenciador != null) {
                try {
                    aplicacao.gerenciador.close();
                } catch (RuntimeException falhaFechamento) {
                    e.addSuppressed(falhaFechamento);
                }
            }
            if (aplicacao.framePrincipal != null) aplicacao.framePrincipal.dispose();
            JOptionPane.showMessageDialog(null,
                    "Não foi possível iniciar a Agência de Voos.\n" + e.getMessage()
                    + "\nVerifique a permissão de acesso à pasta dados e tente novamente.",
                    "Erro de inicialização", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void iniciar() {
        gerenciador = new GerenciadorBase();
        framePrincipal = new JFrame("Agência de Voos");
        framePrincipal.setSize(1080, 720);
        framePrincipal.setMinimumSize(new Dimension(900, 620));
        framePrincipal.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        framePrincipal.setLocationRelativeTo(null);
        framePrincipal.setResizable(true);
        framePrincipal.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                encerrar();
            }
        });
        montarTelas();
        framePrincipal.setVisible(true);
        if (!gerenciador.getServico().getAvisosInicializacao().isEmpty()) {
            JOptionPane.showMessageDialog(framePrincipal,
                    String.join("\n", gerenciador.getServico().getAvisosInicializacao()),
                    "Verificação dos dados", JOptionPane.WARNING_MESSAGE);
        }
    }

    private void montarTelas() {
        AgenciaService agenciaService = gerenciador.getServico();
        CardLayout cardLayout = new CardLayout();
        JPanel cards = new JPanel(cardLayout);
        cards.setBackground(COR_FUNDO);
        Runnable voltar = () -> cardLayout.show(cards, "menu");
        TelaClientes painelClientes = new TelaClientes(voltar, agenciaService);
        TelaVoos painelVoos = new TelaVoos(voltar, agenciaService);
        TelaAssociacoes painelAssociacoes = new TelaAssociacoes(voltar, agenciaService);
        cards.add(criarMenu(cardLayout, cards, painelClientes, painelVoos,
                painelAssociacoes, this::gerarBackup, this::restaurarBackup, this::encerrar), "menu");
        cards.add(painelClientes, "clientes");
        cards.add(painelVoos, "voos");
        cards.add(painelAssociacoes, "associacoes");
        framePrincipal.setContentPane(cards);
        framePrincipal.revalidate();
        framePrincipal.repaint();
    }

    private void encerrar() {
        try {
            gerenciador.close();
        } catch (RuntimeException e) {
            JOptionPane.showMessageDialog(framePrincipal, "Falha ao fechar os arquivos:\n" + e.getMessage(),
                    "Encerramento", JOptionPane.ERROR_MESSAGE);
        } finally {
            framePrincipal.dispose();
        }
    }

    private void gerarBackup() {
        JFileChooser seletor = new JFileChooser();
        seletor.setDialogTitle("Escolha onde salvar o backup");
        seletor.setSelectedFile(new File("agencia-voos-backup.avb"));
        if (seletor.showSaveDialog(framePrincipal) != JFileChooser.APPROVE_OPTION) return;
        Path destino = seletor.getSelectedFile().toPath().toAbsolutePath().normalize();
        if (Files.exists(destino) && JOptionPane.showConfirmDialog(framePrincipal,
                "O arquivo já existe. Deseja substituí-lo por um novo backup?", "Confirmar substituição",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
        framePrincipal.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        try {
            BackupService.ResultadoBackup resultado = gerenciador.gerarBackup(destino);
            montarTelas();
            String reducao = resultado.tamanhoOriginalBytes() == 0
                    ? "não aplicável (base com 0 bytes)"
                    : String.format(Locale.forLanguageTag("pt-BR"), "%.2f%%", resultado.reducaoPercentual());
            JOptionPane.showMessageDialog(framePrincipal,
                    "Backup gerado em:\n" + destino + "\n\nTamanho original: "
                    + resultado.tamanhoOriginalBytes() + " bytes\nTamanho do backup: "
                    + resultado.tamanhoBackupBytes() + " bytes\nRedução: " + reducao,
                    "Backup concluído", JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception e) {
            mostrarFalhaOperacao("Não foi possível gerar o backup", e);
        } finally {
            framePrincipal.setCursor(Cursor.getDefaultCursor());
        }
    }

    private void restaurarBackup() {
        JFileChooser seletor = new JFileChooser();
        seletor.setDialogTitle("Selecione o arquivo de backup");
        if (seletor.showOpenDialog(framePrincipal) != JFileChooser.APPROVE_OPTION) return;
        int confirmacao = JOptionPane.showConfirmDialog(framePrincipal,
                "A base ativa será substituída pelo conteúdo do backup.\n"
                + "Uma cópia da base atual será preservada. Deseja continuar?",
                "Confirmar restauração", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirmacao != JOptionPane.YES_OPTION) return;
        framePrincipal.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        try {
            Path anterior = gerenciador.restaurarBackup(seletor.getSelectedFile().toPath());
            montarTelas();
            JOptionPane.showMessageDialog(framePrincipal,
                    "Backup restaurado. Os cadastros e check-ins foram verificados.\n"
                    + "A base anterior ficou preservada em:\n" + anterior,
                    "Restauração concluída", JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception e) {
            mostrarFalhaOperacao("Não foi possível restaurar o backup", e);
        } finally {
            framePrincipal.setCursor(Cursor.getDefaultCursor());
        }
    }

    private void mostrarFalhaOperacao(String titulo, Exception falha) {
        boolean baseDisponivel = true;
        try {
            montarTelas();
        } catch (RuntimeException e) {
            baseDisponivel = false;
            falha.addSuppressed(e);
        }
        JOptionPane.showMessageDialog(framePrincipal,
                titulo + ":\n" + falha.getMessage()
                + (baseDisponivel ? "\nA base ativa continua disponível."
                        : "\nA base não pôde ser reaberta. Feche o aplicativo e confira a cópia preservada."),
                "Operação interrompida", JOptionPane.ERROR_MESSAGE);
        if (!baseDisponivel) framePrincipal.dispose();
    }

    private static JPanel criarMenu(CardLayout cardLayout, JPanel cards,
                                    TelaClientes painelClientes, TelaVoos painelVoos,
                                    TelaAssociacoes painelAssociacoes, Runnable gerarBackup,
                                    Runnable restaurarBackup, Runnable encerrar) {
        JPanel painelFundo = new JPanel(new BorderLayout());
        painelFundo.setBackground(COR_FUNDO);
        painelFundo.setBorder(new EmptyBorder(24, 24, 24, 24));

        JPanel painelCabecalho = new JPanel();
        painelCabecalho.setOpaque(false);
        painelCabecalho.setLayout(new BoxLayout(painelCabecalho, BoxLayout.Y_AXIS));

        JLabel lblTitulo = new JLabel("Agência de Voos");
        lblTitulo.setFont(new Font("Segoe UI", Font.BOLD, 30));
        lblTitulo.setForeground(COR_TEXTO);
        lblTitulo.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel lblSubtitulo = new JLabel("Clientes, voos, check-in e proteção dos dados em um só lugar");
        lblSubtitulo.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        lblSubtitulo.setForeground(COR_MUTED);
        lblSubtitulo.setAlignmentX(Component.CENTER_ALIGNMENT);

        painelCabecalho.add(Box.createVerticalStrut(8));
        painelCabecalho.add(lblTitulo);
        painelCabecalho.add(Box.createVerticalStrut(6));
        painelCabecalho.add(lblSubtitulo);

        JPanel painelBotoes = new JPanel(new GridLayout(3, 2, 14, 14));
        painelBotoes.setOpaque(false);
        painelBotoes.setBorder(new EmptyBorder(28, 45, 18, 45));

        JButton btnGerenciarClientes = criarBotaoPrimario("Gerenciar Clientes", COR_PRIMARIA);
        JButton btnGerenciarVoos = criarBotaoPrimario("Gerenciar Voos", COR_SECUNDARIA);
        JButton btnAssociacoes = criarBotaoPrimario("Check-in", Tema.SUCESSO);
        JButton btnBackup = criarBotaoPrimario("Gerar backup", Tema.NEUTRA);
        JButton btnRestaurar = criarBotaoPrimario("Restaurar backup", Tema.AVISO);
        JButton btnSair = criarBotaoSecundario("Sair");

        btnGerenciarClientes.addActionListener(e -> {
            painelClientes.atualizarTela();
            cardLayout.show(cards, "clientes");
        });
        btnGerenciarVoos.addActionListener(e -> {
            painelVoos.atualizarTela();
            cardLayout.show(cards, "voos");
        });
        btnAssociacoes.addActionListener(e -> {
            painelAssociacoes.atualizarTela();
            cardLayout.show(cards, "associacoes");
        });
        btnBackup.addActionListener(e -> gerarBackup.run());
        btnRestaurar.addActionListener(e -> restaurarBackup.run());
        btnSair.addActionListener(e -> encerrar.run());

        painelBotoes.add(btnGerenciarClientes);
        painelBotoes.add(btnGerenciarVoos);
        painelBotoes.add(btnAssociacoes);
        painelBotoes.add(btnBackup);
        painelBotoes.add(btnRestaurar);
        painelBotoes.add(btnSair);

        painelFundo.add(painelCabecalho, BorderLayout.NORTH);
        painelFundo.add(painelBotoes, BorderLayout.CENTER);

        return painelFundo;
    }

    private static JButton criarBotaoPrimario(String texto, Color cor) {
        JButton botao = new JButton(texto);
        botao.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        botao.setOpaque(true);
        botao.setFont(new Font("Segoe UI", Font.BOLD, 16));
        botao.setBackground(cor);
        botao.setForeground(Color.WHITE);
        botao.setContentAreaFilled(true);
        botao.setFocusPainted(false);
        botao.setCursor(new Cursor(Cursor.HAND_CURSOR));
        botao.setBorder(BorderFactory.createEmptyBorder(14, 20, 14, 20));
        botao.setPreferredSize(new Dimension(260, 58));
        return botao;
    }

    private static JButton criarBotaoSecundario(String texto) {
        JButton botao = new JButton(texto);
        botao.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        botao.setOpaque(true);
        botao.setFont(new Font("Segoe UI", Font.PLAIN, 15));
        botao.setBackground(Tema.VOLTAR);
        botao.setForeground(Tema.TEXTO_CAMPO);
        botao.setContentAreaFilled(true);
        botao.setFocusPainted(false);
        botao.setCursor(new Cursor(Cursor.HAND_CURSOR));
        botao.setBorder(BorderFactory.createEmptyBorder(12, 20, 12, 20));
        botao.setPreferredSize(new Dimension(260, 52));
        return botao;
    }
}
