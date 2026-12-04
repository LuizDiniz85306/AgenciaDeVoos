import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.List;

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
                painelAssociacoes, agenciaService, this::gerarBackup, this::restaurarBackup, this::encerrar), "menu");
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
                                    TelaAssociacoes painelAssociacoes, AgenciaService agenciaService, Runnable gerarBackup,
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
        painelBotoes.setBorder(new EmptyBorder(12, 45, 18, 45));

        JButton btnGerenciarClientes = criarBotaoPrimario("Gerenciar Clientes");
        JButton btnGerenciarVoos = criarBotaoPrimario("Gerenciar Voos");
        JButton btnAssociacoes = criarBotaoPrimario("Check-in");
        JButton btnBackup = criarBotaoPrimario("Gerar backup");
        JButton btnRestaurar = criarBotaoPrimario("Restaurar backup");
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

        JPanel topo = new JPanel(new BorderLayout(0, 8));
        topo.setOpaque(false);
        topo.add(painelCabecalho, BorderLayout.NORTH);
        JPanel busca = new JPanel(new BorderLayout(8, 0));
        busca.setOpaque(false);
        busca.setBorder(new EmptyBorder(8, 45, 0, 45));
        JTextField termo = new JTextField() {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (getText().isEmpty() && !hasFocus()) {
                    g.setColor(Tema.NEUTRA);
                    g.setFont(getFont());
                    String dica = "Pesquise por cliente, código, origem ou destino";
                    g.drawString(dica, 12, (getHeight() + g.getFontMetrics().getAscent()) / 2 - 2);
                }
            }
        };
        termo.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        termo.setBackground(Tema.CAMPO);
        termo.setForeground(Tema.TEXTO_CAMPO);
        termo.setCaretColor(Tema.TEXTO_CAMPO);
        termo.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Tema.BORDA), new EmptyBorder(8, 10, 8, 10)));
        termo.getAccessibleContext().setAccessibleName("Pesquise por cliente, código, origem ou destino");
        JButton pesquisar = criarBotaoPrimario("Pesquisar");
        pesquisar.setFont(new Font("Segoe UI", Font.BOLD, 13));
        pesquisar.setPreferredSize(new Dimension(110, 38));
        JButton limpar = criarBotaoSecundario("Limpar");
        limpar.setFont(new Font("Segoe UI", Font.BOLD, 13));
        limpar.setPreferredSize(new Dimension(80, 38));
        JPanel acoesBusca = new JPanel(new GridLayout(1, 2, 8, 0));
        acoesBusca.setOpaque(false);
        acoesBusca.add(pesquisar);
        acoesBusca.add(limpar);
        busca.add(termo, BorderLayout.CENTER);
        busca.add(acoesBusca, BorderLayout.EAST);
        topo.add(busca, BorderLayout.CENTER);

        DefaultListModel<PesquisaGlobal.Resultado> modelo = new DefaultListModel<>();
        JList<PesquisaGlobal.Resultado> lista = new JList<>(modelo);
        lista.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        lista.setBackground(Tema.PAINEL);
        lista.setForeground(Tema.TEXTO);
        lista.setSelectionBackground(Tema.SELECAO);
        lista.setSelectionForeground(Color.WHITE);
        lista.setFixedCellHeight(30);
        lista.setBorder(new EmptyBorder(4, 6, 4, 6));
        JScrollPane rolagem = new JScrollPane(lista);
        rolagem.setBorder(BorderFactory.createLineBorder(Tema.BORDA));
        JLabel estado = new JLabel("Resultados");
        estado.setForeground(Tema.TEXTO);
        JButton recolher = criarBotaoSecundario("Recolher");
        recolher.setFont(new Font("Segoe UI", Font.BOLD, 12));
        recolher.setPreferredSize(new Dimension(112, 28));
        JPanel cabecalhoResultados = new JPanel(new BorderLayout());
        cabecalhoResultados.setOpaque(false);
        cabecalhoResultados.add(estado, BorderLayout.CENTER);
        cabecalhoResultados.add(recolher, BorderLayout.EAST);
        JPanel resultados = new JPanel(new BorderLayout(0, 5));
        resultados.setBackground(Tema.PAINEL);
        resultados.setBorder(new EmptyBorder(6, 8, 6, 8));
        resultados.add(cabecalhoResultados, BorderLayout.NORTH);
        resultados.add(rolagem, BorderLayout.CENTER);
        resultados.setPreferredSize(new Dimension(0, 146));
        resultados.setVisible(false);
        topo.add(resultados, BorderLayout.SOUTH);
        Runnable executarBusca = () -> {
            try {
                List<PesquisaGlobal.Resultado> encontrados = PesquisaGlobal.buscar(agenciaService, termo.getText());
                modelo.clear();
                encontrados.forEach(modelo::addElement);
                estado.setText(encontrados.isEmpty() ? "Nenhum cliente ou voo encontrado"
                        : encontrados.size() + " resultado(s) — clique para ver detalhes");
                rolagem.setVisible(true);
                recolher.setText("Recolher");
                resultados.setPreferredSize(new Dimension(0, 146));
                resultados.setVisible(true);
                topo.revalidate();
            } catch (IllegalArgumentException e) {
                JOptionPane.showMessageDialog(painelFundo, e.getMessage(), "Pesquisa", JOptionPane.WARNING_MESSAGE);
            } catch (RuntimeException e) {
                JOptionPane.showMessageDialog(painelFundo, e.getMessage(), "Erro na pesquisa", JOptionPane.ERROR_MESSAGE);
            }
        };
        pesquisar.addActionListener(e -> executarBusca.run());
        termo.addActionListener(e -> executarBusca.run());
        limpar.addActionListener(e -> {
            termo.setText("");
            modelo.clear();
            resultados.setVisible(false);
            topo.revalidate();
            termo.requestFocusInWindow();
        });
        recolher.addActionListener(e -> {
            boolean mostrar = !rolagem.isVisible();
            rolagem.setVisible(mostrar);
            recolher.setText(mostrar ? "Recolher" : "Expandir");
            resultados.setPreferredSize(new Dimension(0, mostrar ? 146 : 43));
            topo.revalidate();
        });
        Runnable abrirDetalhes = () -> {
            PesquisaGlobal.Resultado selecionado = lista.getSelectedValue();
            if (selecionado == null) return;
            try {
                JTextArea detalhes = new JTextArea(PesquisaGlobal.detalhes(agenciaService, selecionado));
                detalhes.setEditable(false);
                detalhes.setFont(new Font("Segoe UI", Font.PLAIN, 14));
                detalhes.setBackground(Tema.PAINEL);
                detalhes.setForeground(Tema.TEXTO);
                detalhes.setBorder(new EmptyBorder(12, 12, 12, 12));
                JScrollPane painel = new JScrollPane(detalhes);
                painel.setPreferredSize(new Dimension(480, 260));
                JOptionPane.showMessageDialog(painelFundo, painel, "Detalhes do " +
                        (selecionado.tipo() == PesquisaGlobal.Tipo.CLIENTE ? "cliente" : "voo"),
                        JOptionPane.INFORMATION_MESSAGE);
            } catch (RuntimeException e) {
                JOptionPane.showMessageDialog(painelFundo, e.getMessage(), "Erro ao consultar detalhes",
                        JOptionPane.ERROR_MESSAGE);
            }
        };
        lista.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)
                        && lista.locationToIndex(e.getPoint()) >= 0
                        && lista.getCellBounds(lista.locationToIndex(e.getPoint()),
                                lista.locationToIndex(e.getPoint())).contains(e.getPoint())) abrirDetalhes.run();
            }
        });
        lista.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "detalhes");
        lista.getActionMap().put("detalhes", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { abrirDetalhes.run(); }
        });
        painelFundo.add(topo, BorderLayout.NORTH);
        painelFundo.add(painelBotoes, BorderLayout.CENTER);

        return painelFundo;
    }

    private static JButton criarBotaoPrimario(String texto) {
        JButton botao = new JButton(texto);
        botao.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        botao.setOpaque(true);
        botao.setFont(new Font("Segoe UI", Font.BOLD, 16));
        botao.setBackground(Tema.PRIMARIA);
        botao.setForeground(Color.WHITE);
        botao.setContentAreaFilled(true);
        botao.setCursor(new Cursor(Cursor.HAND_CURSOR));
        botao.setBorder(BorderFactory.createEmptyBorder(14, 20, 14, 20));
        botao.setPreferredSize(new Dimension(260, 58));
        Tema.estilizarBotao(botao, Tema.PRIMARIA);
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
        botao.setCursor(new Cursor(Cursor.HAND_CURSOR));
        botao.setBorder(BorderFactory.createEmptyBorder(12, 20, 12, 20));
        botao.setPreferredSize(new Dimension(260, 52));
        Tema.estilizarBotao(botao, Tema.VOLTAR);
        return botao;
    }
}
