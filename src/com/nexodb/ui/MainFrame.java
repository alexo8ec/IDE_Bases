package com.nexodb.ui;

import com.nexodb.db.RelatedTableMigration;

import static com.nexodb.util.I18n.tr;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.AiSchemaContext;
import com.nexodb.db.PostgresSupport;
import com.nexodb.db.QueryResult;
import com.nexodb.db.SchemaItem;
import com.nexodb.db.SchemaMetadataReader;
import com.nexodb.db.SchemaObjectLister;
import com.nexodb.db.StoredObjectService;
import com.nexodb.db.StoredObjectWriteReview;
import com.nexodb.db.TableMaintenance;
import com.nexodb.db.DatabaseTableMaintenance;
import com.nexodb.db.ExplorerSql;
import com.nexodb.db.SqlBackupService;
import com.nexodb.db.DatabaseCreationReview;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import com.nexodb.update.UpdateService;
import com.nexodb.update.VersionHistory;
import com.nexodb.util.ProfileStore;
import com.nexodb.util.SecretStore;
import com.nexodb.util.DataExporter;
import com.nexodb.util.StoredObjectFormatStore;
import com.nexodb.util.BackgroundOperations;
import com.nexodb.util.AppSettings;
import com.nexodb.util.WorkspaceLayoutStore;
import com.nexodb.util.SqlDraftStore;
import com.nexodb.util.SqlFiles;
import com.nexodb.tools.SqlProjectService;
import java.util.function.Consumer;

import javax.swing.*;
import javax.imageio.ImageIO;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeWillExpandListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.ExpandVetoException;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class MainFrame extends JFrame {
    /** Small VS-style unread badge painted over the bell, not as button text. */
    static final class NotificationBadgeButton extends JButton {
        private int badgeCount;

        void setBadgeCount(int count) {
            int normalized = Math.max(0, count);
            if (badgeCount == normalized) return;
            badgeCount = normalized;
            repaint();
        }

        int badgeCount() { return badgeCount; }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            if (badgeCount <= 0) return;
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                String value = badgeCount > 99 ? "99+" : Integer.toString(badgeCount);
                Font font = getFont().deriveFont(Font.BOLD, 9f);
                g.setFont(font);
                FontMetrics metrics = g.getFontMetrics();
                int diameter = Math.max(15, metrics.stringWidth(value) + 8);
                int x = getWidth() - diameter - 1;
                int y = 1;
                g.setColor(ThemeManager.color(0xD83B5B, 0xF06B83));
                g.fillOval(x, y, diameter, diameter);
                g.setColor(Color.WHITE);
                int textX = x + (diameter - metrics.stringWidth(value)) / 2;
                int textY = y + (diameter - metrics.getHeight()) / 2 + metrics.getAscent();
                g.drawString(value, textX, textY);
            } finally {
                g.dispose();
            }
        }
    }

    private final ProfileStore profileStore = new ProfileStore();
    private final SecretStore secretStore = new SecretStore();
    private final com.nexodb.db.ScheduledTaskSecrets scheduledTaskSecrets = new com.nexodb.db.ScheduledTaskSecrets(secretStore);
    private final UpdateService updateService = new UpdateService();
    private final DefaultListModel<ConnectionProfile> profileModel = new DefaultListModel<>();
    private final JList<ConnectionProfile> profileList = new JList<>(profileModel);
    private final LazyNode objectRoot = new LazyNode(new SchemaItem(SchemaItem.Kind.ROOT, "", "", tr("Conexiones activas"), ""), true, null);
    private final DefaultTreeModel objectModel = new DefaultTreeModel(objectRoot);
    private final JTree objectTree = new JTree(objectModel);
    private final JTextField objectSearch = new JTextField();
    private final DefaultListModel<SchemaItem> searchResultModel = new DefaultListModel<>();
    private final JList<SchemaItem> searchResults = new JList<>(searchResultModel);
    private JLabel connectionCountLabel;
    private final CardLayout objectCards = new CardLayout();
    private final JPanel objectCenter = new JPanel(objectCards);
    private final JLabel status = UiLanguage.text(new JLabel(tr("Listo")), UiLanguage.key("Listo"));
    private final NotificationBadgeButton notificationButton = new NotificationBadgeButton();
    private final JProgressBar busyBar = new SmoothProgressBar();
    private final JTabbedPane workspaceTabs = new SafeTabbedPane();
    private final QueryPanel queryPanel = new QueryPanel(this::setStatus, this::setBusy,
            SqlDraftStore.configured(), workspaceTabs);
    private final Set<JdbcSession> tableMaintenanceInProgress = new HashSet<>();
    private final JTabbedPane navigator = new JTabbedPane();
    private final JPanel navigatorBody = new JPanel(new CardLayout());
    private final JPanel navigatorEmpty = new JPanel(new BorderLayout());
    private JComponent profilesPanel;
    private JComponent objectsPanel;
    private JToggleButton connectionsToggle;
    private JToggleButton objectsToggle;
    private boolean connectionsVisible = true;
    private boolean objectsVisible = true;
    private JPanel workspaceHost;
    private JPanel toolbarModes;
    private JPanel mainToolbarSurface;
    private JPanel workspaceEmpty;
    private JSplitPane mainSplit;
    private JPanel explorerShell;
    private JComponent navigatorHeader;
    private JLabel explorerTitle;
    private JLabel explorerEngineBadge;
    private JButton explorerToggle;
    private JToggleButton explorerPin;
    private JButton workspaceToggle;
    /** Compact Visual Studio-style repository picker in the status bar. */
    private JButton repositorySelector;
    private VerticalExplorerTab explorerVerticalTab;
    private JDialog floatingExplorer;
    private boolean explorerVisible = true;
    private boolean explorerPinned = true;
    private int explorerWidth = 0;
    private final JButton connectButton = UiLanguage.text(new JButton(tr("Conectar")), UiLanguage.key("Conectar"));
    private final JButton disconnectButton = UiLanguage.text(new JButton(tr("Desconectar")), UiLanguage.key("Desconectar"));
    private final JButton refreshButton = UiLanguage.text(new JButton(tr("Actualizar objetos")), UiLanguage.key("Actualizar objetos"));
    private final JButton compareButton = UiLanguage.text(new JButton(tr("Comparar esquemas")), UiLanguage.key("Comparar esquemas"));
    private final JButton operationsButton = UiLanguage.text(new JButton(),UiLanguage.key("Operaciones en segundo plano"));
    private final BackgroundOperations.Listener operationsListener=this::updateOperationsIndicator;
    private final com.nexodb.util.WorkspaceRecoveryStore workspaceRecovery=com.nexodb.util.WorkspaceRecoveryStore.configured();
    private final WorkspaceLayoutStore workspaceLayouts=WorkspaceLayoutStore.configured();
    private final Timer recoveryTimer;
    private final Map<String, JdbcSession> sessions = new LinkedHashMap<>();
    private final Map<String, InterruptedConnection> interruptedConnections = new LinkedHashMap<>();
    private final Set<String> connectingProfiles = new HashSet<>();
    private final Set<JdbcSession> loadingCatalogs = Collections.newSetFromMap(new IdentityHashMap<>());

    private record InterruptedConnection(String database, LazyNode node, java.util.concurrent.CompletableFuture<Void> closed) {}
    private final Set<String> readingConnectionCredentials = new HashSet<>();
    private JdbcSession session;
    private int busyDepth;
    private int searchGeneration;
    private boolean checkingUpdates;
    private UpdateService.UpdateInfo pendingUpdateNotification;
    private JDialog notificationsDialog;
    private final ComparisonChoices schemaChoices = new ComparisonChoices();
    private final ComparisonChoices dataChoices = new ComparisonChoices();
    private final java.util.Set<String> guidedConnections = new java.util.HashSet<>();
    private JComponent gettingStarted;
    private final com.nexodb.db.ScheduledTasks scheduledTasks=new com.nexodb.db.ScheduledTasks(
            Boolean.getBoolean("nexodb.disableDraftPersistence")?null:com.nexodb.util.AppSettings.file().resolveSibling("scheduled-tasks.properties"),
            id->profileStore.load().stream().filter(p->p.id().equals(id)).findFirst().orElse(null),
            id->scheduledTaskSecrets.has(id)?scheduledTaskSecrets.load(id):null,
            message->SwingUtilities.invokeLater(()->setStatus(message)),!Boolean.getBoolean("nexodb.disableDraftPersistence"));

    public MainFrame() {
        this(false);
    }

    public MainFrame(boolean offerGettingStarted) {
        super(com.nexodb.util.ProductBrand.TITLE);
        recoveryTimer=new Timer(2_000,e->workspaceRecovery.checkpoint(session==null?"":session.profile().name(),queryPanel.activeDatabase(),BackgroundOperations.snapshots()));
        loadApplicationIcons();
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(980, 680));
        setSize(1320, 840);
        setLocationRelativeTo(null);
        fitMacWindow();
        queryPanel.setDatabaseChangeConsumer(database -> {
            if (!objectSearch.getText().isBlank()) searchObjects();
        });
        queryPanel.setPostgresDatabaseSwitch((database, ready) -> switchPostgresDatabase(session, database, ready));
        queryPanel.setQueryConnections(() -> List.copyOf(sessions.values()));
        queryPanel.setColumnEditor((origin,target,column,delete)->{
            TableWorkbenchPanel panel=openTable(origin,target.table(),TableWorkbenchPanel.COLUMNS);
            if(panel!=null)panel.requestColumnAction(column,delete);
        });
        queryPanel.setToolHandler(this::openQueryTool);
        queryPanel.setLargeSqlFileHandler(this::openLargeSqlFile);
        queryPanel.setWorkspaceVisibilityHandler(this::setWorkspaceVisible);
        scheduledTasks.setLicenseCheck(LicenseGate::licensed);
        setJMenuBar(buildMenu());
        setContentPane(buildContent());
        restoreLastWorkspace();
        var recovery=workspaceRecovery.start();recoveryTimer.start();
        BackgroundOperations.addListener(operationsListener);updateOperationsIndicator();
        UiDesign.enhance(this);
        configureProfiles();
        configureTree();
        loadProfilesAsync(offerGettingStarted);
        updateConnectionActions();
        scheduleAutomaticUpdateCheck();
        if(recovery.unexpectedShutdown())SwingUtilities.invokeLater(()->{addToolTab(tr("Recuperación"),new WorkspaceRecoveryPanel(recovery));setStatus(tr("Se restauraron los borradores del cierre inesperado. Revisa las tareas interrumpidas."));});
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { requestExit(); }
        });
    }

    private void requestExit() {
        int answer = JOptionPane.showConfirmDialog(DialogPosition.owner(this),
                tr("¿Deseas salir de AdisDB?"), tr("Salir de AdisDB"),
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer == JOptionPane.YES_OPTION && exitApplication()) {
            // On macOS the AWT event thread can remain alive after the last
            // window is disposed. End the process only after all resources
            // have been closed successfully.
            System.exit(0);
        }
    }

    private void loadApplicationIcons() {
        try {
            BufferedImage source = ImageIO.read(MainFrame.class.getResource("/com/nexodb/assets/adisdb-icon.png"));
            if (source == null) return;
            List<Image> icons = new ArrayList<>();
            for (int size : new int[]{16, 24, 32, 48, 64, 128, 256}) {
                icons.add(source.getScaledInstance(size, size, Image.SCALE_SMOOTH));
            }
            setIconImages(icons);
        } catch (Exception ignored) {
        }
    }

    private JComponent buildContent() {
        JPanel root = new JPanel(new BorderLayout());
        root.add(buildMainToolbar(), BorderLayout.NORTH);

        profilesPanel = buildProfilesPanel();
        objectsPanel = buildObjectsPanel();
        installNavigatorTabs();
        navigator.putClientProperty("JTabbedPane.tabType", "card");
        navigator.setTabPlacement(JTabbedPane.TOP);
        navigator.setTabLayoutPolicy(JTabbedPane.WRAP_TAB_LAYOUT);
        navigator.setFocusable(false);
        navigator.setMinimumSize(new Dimension(250, 0));
        navigator.setPreferredSize(new Dimension(310, 0));

        workspaceTabs.putClientProperty("JTabbedPane.tabType", "card");
        workspaceTabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        workspaceTabs.addChangeListener(e -> refreshToolbarContext());
        refreshToolbarContext();
        explorerShell = buildExplorerShell();
        workspaceHost = new JPanel(new CardLayout());
        workspaceEmpty = buildWorkspaceEmpty();
        workspaceHost.add(workspaceTabs, "workspace");
        workspaceHost.add(workspaceEmpty, "empty");
        queryPanel.acceptSqlFilesOn(workspaceTabs, () -> setWorkspaceVisible(true));
        queryPanel.acceptSqlFilesOn(workspaceEmpty, () -> setWorkspaceVisible(true));
        mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, explorerShell, workspaceHost);
        explorerShell.setMinimumSize(new Dimension(260, 0));
        workspaceHost.setMinimumSize(new Dimension(420, 0));
        explorerWidth = defaultExplorerWidth();
        mainSplit.setDividerLocation(explorerWidth);
        mainSplit.setResizeWeight(0.0);
        mainSplit.setDividerSize(4);
        mainSplit.setContinuousLayout(true);
        mainSplit.setBorder(null);
        mainSplit.setOneTouchExpandable(false);
        mainSplit.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, e -> {
            if (explorerVisible && floatingExplorer == null) {
                int location = mainSplit.getDividerLocation();
                if (location > 0) explorerWidth = clampExplorerWidth(location);
            }
        });
        SwingUtilities.invokeLater(() -> {
            if (mainSplit == null) return;
            mainSplit.setDividerLocation(clampExplorerWidth(explorerWidth));
            Component divider = mainSplit.getComponentCount() > 2 ? mainSplit.getComponent(2) : null;
            if (divider != null) {
                divider.setCursor(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR));
                if (divider instanceof JComponent component) {
                    component.setToolTipText(tr("Arrastra para cambiar el ancho del explorador"));
                    component.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 1,
                            ThemeManager.seam()));
                }
            }
        });
        JPanel dock = new JPanel(new BorderLayout());
        dock.setBorder(new EmptyBorder(6, 6, 6, 6));
        dock.add(mainSplit, BorderLayout.CENTER);
        root.add(dock, BorderLayout.CENTER);
        styleWorkspaceShells();
        // Keep the notification affordance on the query connection strip,
        // immediately after its explanatory text, instead of consuming a
        // second application-wide status row.
        configureNotificationButton();
        queryPanel.setApplicationStatusLabel(status);
        queryPanel.setStatusAccessory(notificationButton);
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_B, KeyEvent.CTRL_DOWN_MASK), "toggle-explorer");
        getRootPane().getActionMap().put("toggle-explorer", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { toggleExplorer(); }
        });
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_Q, KeyEvent.CTRL_DOWN_MASK), "command-palette");
        getRootPane().getActionMap().put("command-palette", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { openCommandPalette(); }
        });

        return root;
    }

    /** Configures the reusable notification entry point on the query strip. */
    private void configureNotificationButton() {
        notificationButton.setIcon(IconFactory.of(IconFactory.Kind.NOTIFICATIONS, 16));
        notificationButton.setText("");
        notificationButton.setFocusable(false);
        notificationButton.setMargin(new Insets(2, 5, 2, 5));
        notificationButton.setPreferredSize(new Dimension(30, 25));
        notificationButton.putClientProperty("JButton.buttonType", "toolBarButton");
        notificationButton.setToolTipText(tr("Notificaciones"));
        notificationButton.addActionListener(e -> showNotifications());
        updateNotificationBadge();
    }

    private void updateNotificationBadge() {
        if (notificationButton == null) return;
        int count = pendingUpdateNotification == null ? 0 : 1;
        notificationButton.setBadgeCount(count);
        notificationButton.setToolTipText(count == 0 ? tr("No hay notificaciones")
                : tr("Hay ") + count + tr(" notificación(es) nueva(s)"));
    }

    private void showNotifications() {
        if (notificationsDialog != null && notificationsDialog.isShowing()) {
            notificationsDialog.toFront();
            return;
        }
        JDialog dialog = new JDialog(this, tr("Notificaciones"), Dialog.ModalityType.MODELESS);
        notificationsDialog = dialog;
        dialog.setUndecorated(true);
        JPanel content = new JPanel(new BorderLayout());
        content.setOpaque(true);
        content.setBackground(ThemeManager.surface());
        content.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(ThemeManager.color(0xC9C9D1, 0x4A4A50)),
                new EmptyBorder(1, 1, 1, 1)));

        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        header.setBorder(new EmptyBorder(9, 11, 8, 8));
        JPanel headerText = new JPanel();
        headerText.setOpaque(false);
        headerText.setLayout(new BoxLayout(headerText, BoxLayout.Y_AXIS));
        JLabel title = new JLabel(tr("Notificaciones"), IconFactory.of(IconFactory.Kind.NOTIFICATIONS, 16), JLabel.LEADING);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 14f));
        headerText.add(title);
        JLabel total = new JLabel(tr("Total: ") + (pendingUpdateNotification == null ? 0 : 1));
        total.setFont(total.getFont().deriveFont(Font.PLAIN, 11f));
        total.setForeground(ThemeManager.muted());
        headerText.add(total);
        header.add(headerText, BorderLayout.WEST);
        JPanel headerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        headerActions.setOpaque(false);
        JButton clearAll = new JButton(tr("Descartar todo"));
        clearAll.putClientProperty("JButton.buttonType", "toolBarButton");
        clearAll.setForeground(ThemeManager.accent());
        clearAll.setMargin(new Insets(3, 5, 3, 5));
        clearAll.addActionListener(e -> { pendingUpdateNotification = null; updateNotificationBadge(); dialog.dispose(); });
        JButton close = new JButton(IconFactory.of(IconFactory.Kind.CLOSE, 14));
        close.putClientProperty("JButton.buttonType", "toolBarButton");
        close.setFocusable(false);
        close.setMargin(new Insets(3, 4, 3, 4));
        close.setToolTipText(tr("Cerrar"));
        close.addActionListener(e -> dialog.dispose());
        headerActions.add(clearAll);
        headerActions.add(close);
        header.add(headerActions, BorderLayout.EAST);
        content.add(header, BorderLayout.NORTH);

        if (pendingUpdateNotification == null) {
            JLabel empty = new JLabel(tr("No hay notificaciones nuevas."), IconFactory.of(IconFactory.Kind.INFO, 16), JLabel.LEADING);
            empty.setBorder(new EmptyBorder(22, 13, 26, 13));
            empty.setForeground(ThemeManager.color(0x616161, 0xC8C8C8));
            JPanel emptyState = new JPanel(new BorderLayout());
            emptyState.setOpaque(false);
            emptyState.add(empty, BorderLayout.NORTH);
            content.add(emptyState, BorderLayout.CENTER);
        } else {
            UpdateService.UpdateInfo update = pendingUpdateNotification;
            JPanel card = new JPanel(new BorderLayout(7, 5));
            card.setOpaque(false);
            card.setBorder(new CompoundBorder(
                    new MatteBorder(1, 0, 0, 0, ThemeManager.color(0xE2E2E6, 0x3F3F46)),
                    new EmptyBorder(10, 12, 11, 12)));
            JLabel previous = new JLabel(tr("Ahora"));
            previous.setFont(previous.getFont().deriveFont(Font.PLAIN, 11f));
            previous.setForeground(ThemeManager.muted());
            JLabel heading = new JLabel(tr("Actualización de AdisDB") + " · " + update.version(),
                    IconFactory.of(IconFactory.Kind.UPDATE, 16), JLabel.LEADING);
            heading.setFont(heading.getFont().deriveFont(Font.BOLD));
            JPanel headingBlock = new JPanel();
            headingBlock.setOpaque(false);
            headingBlock.setLayout(new BoxLayout(headingBlock, BoxLayout.Y_AXIS));
            headingBlock.add(previous);
            headingBlock.add(Box.createVerticalStrut(3));
            headingBlock.add(heading);
            card.add(headingBlock, BorderLayout.NORTH);
            String notes = update.notes().isBlank() ? tr("Hay una nueva versión disponible.") : update.notes();
            JTextArea body = new JTextArea(notes);
            body.setEditable(false); body.setLineWrap(true); body.setWrapStyleWord(true);
            body.setRows(5); body.setColumns(32); body.setOpaque(false);
            body.setBorder(new EmptyBorder(4, 0, 2, 0));
            JScrollPane notesScroll = new JScrollPane(body);
            notesScroll.setBorder(BorderFactory.createLineBorder(ThemeManager.color(0xD6D6DC, 0x4A4A50)));
            notesScroll.setOpaque(false);
            notesScroll.getViewport().setOpaque(false);
            notesScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            notesScroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
            body.setCaretPosition(0);
            card.add(notesScroll, BorderLayout.CENTER);
            JLabel time = new JLabel(tr("Actualización disponible"));
            time.setFont(time.getFont().deriveFont(Font.PLAIN, 11f));
            time.setForeground(ThemeManager.muted());
            JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            actions.setOpaque(false);
            JButton details = new JButton(tr("Ver detalles"));
            JButton install = new JButton(tr("Actualizar ahora"));
            for (JButton action : List.of(details, install)) {
                action.putClientProperty("JButton.buttonType", "toolBarButton");
                action.setMargin(new Insets(3, 0, 3, 12));
            }
            details.setForeground(ThemeManager.accent());
            install.setForeground(ThemeManager.accent());
            details.addActionListener(e -> { dialog.dispose(); showUpdateDetails(update); });
            install.addActionListener(e -> { dialog.dispose(); downloadAndInstall(update); });
            actions.add(details);
            actions.add(install);
            JPanel footer = new JPanel(new BorderLayout());
            footer.setOpaque(false);
            footer.setBorder(new EmptyBorder(3, 12, 9, 12));
            footer.add(time, BorderLayout.NORTH);
            footer.add(actions, BorderLayout.SOUTH);
            content.add(card, BorderLayout.CENTER);
            content.add(footer, BorderLayout.SOUTH);
        }
        dialog.setContentPane(content);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        Rectangle workArea = usableScreenBounds();
        workArea.grow(-8, -8);
        int width = Math.min(430, workArea.width);
        int height = Math.min(pendingUpdateNotification == null ? 180 : 350, workArea.height);
        int maxX = workArea.x + workArea.width - width;
        int maxY = workArea.y + workArea.height - height;
        int x = maxX;
        int y = maxY;
        try {
            Point origin = getLocationOnScreen();
            int right = origin.x + getWidth() - 16;
            int bottom = origin.y + getHeight() - 46;
            x = Math.max(workArea.x, Math.min(maxX, right - width));
            y = Math.max(workArea.y, Math.min(maxY, bottom - height));
        } catch (IllegalComponentStateException ignored) {}
        dialog.setBounds(x, y, width, height);
        dialog.setVisible(true);
    }

    /** Returns the usable monitor area, excluding the taskbar/dock. */
    private Rectangle usableScreenBounds() {
        return DialogPosition.usableBounds(getGraphicsConfiguration());
    }

    private void fitMacWindow() {
        if (!ThemeManager.isMac()) return;
        GraphicsEnvironment graphics = GraphicsEnvironment.getLocalGraphicsEnvironment();
        Rectangle primary = DialogPosition.usableBounds(graphics.getDefaultScreenDevice().getDefaultConfiguration());
        List<Rectangle> screens = Arrays.stream(graphics.getScreenDevices())
                .map(GraphicsDevice::getDefaultConfiguration)
                .map(DialogPosition::usableBounds)
                .toList();
        Rectangle window = getBounds();
        Rectangle area = screenForWindow(window, primary, screens);
        setMinimumSize(new Dimension(Math.min(900, area.width), Math.min(610, area.height)));
        setBounds(DialogPosition.fitBounds(window, area));
    }

    static Rectangle screenForWindow(Rectangle window, Rectangle primary, List<Rectangle> screens) {
        Rectangle best = primary;
        long largest = overlapArea(window, primary);
        for (Rectangle screen : screens) {
            long overlap = overlapArea(window, screen);
            if (overlap > largest) {
                largest = overlap;
                best = screen;
            }
        }
        return best;
    }

    private static long overlapArea(Rectangle window, Rectangle screen) {
        Rectangle overlap = window.intersection(screen);
        return overlap.isEmpty() ? 0 : (long) overlap.width * overlap.height;
    }

    private void showUpdateDetails(UpdateService.UpdateInfo update) {
        if (update == null) return;
        JDialog dialog = new JDialog(this, tr("Actualización de AdisDB"), Dialog.ModalityType.APPLICATION_MODAL);
        JPanel root = new JPanel(new BorderLayout(18, 14));
        root.setBorder(new EmptyBorder(20, 22, 16, 22));
        root.setBackground(ThemeManager.surface());

        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        JLabel icon = new JLabel(IconFactory.of(IconFactory.Kind.UPDATE, 30));
        header.add(icon, BorderLayout.WEST);
        JPanel heading = new JPanel();
        heading.setOpaque(false);
        heading.setLayout(new BoxLayout(heading, BoxLayout.Y_AXIS));
        JLabel title = new JLabel(tr("Lista para instalar"));
        title.setFont(title.getFont().deriveFont(Font.BOLD, 20f));
        JLabel subtitle = new JLabel(tr("Actualización de AdisDB ") + update.version());
        subtitle.setForeground(ThemeManager.muted());
        heading.add(title);
        heading.add(Box.createVerticalStrut(3));
        heading.add(subtitle);
        header.add(heading, BorderLayout.CENTER);
        root.add(header, BorderLayout.NORTH);

        JPanel body = new JPanel(new GridLayout(1, 2, 24, 0));
        body.setOpaque(false);
        JPanel facts = new JPanel();
        facts.setOpaque(false);
        facts.setBorder(new EmptyBorder(6, 2, 6, 2));
        facts.setLayout(new GridBagLayout());
        GridBagConstraints fact = new GridBagConstraints();
        fact.gridx = 0; fact.anchor = GridBagConstraints.NORTHWEST; fact.fill = GridBagConstraints.HORIZONTAL;
        fact.weightx = 1; fact.insets = new Insets(5, 0, 5, 0);
        addUpdateFact(facts, fact, tr("Versión de actualización"), update.version());
        addUpdateFact(facts, fact, tr("Versión actual"), UpdateService.CURRENT_VERSION);
        addUpdateFact(facts, fact, tr("Integridad"), tr("SHA-256 se comprueba antes de instalar"));
        addUpdateFact(facts, fact, tr("Fuente"), tr("Canal HTTPS configurado"));
        body.add(facts);

        JPanel release = new JPanel(new BorderLayout(0, 7));
        release.setOpaque(false);
        JLabel releaseTitle = new JLabel(tr("Novedades de esta versión"));
        releaseTitle.setFont(releaseTitle.getFont().deriveFont(Font.BOLD, 14f));
        release.add(releaseTitle, BorderLayout.NORTH);
        JTextArea notes = new JTextArea(update.notes().isBlank() ? tr("Nueva versión disponible.") : update.notes());
        notes.setEditable(false); notes.setLineWrap(true); notes.setWrapStyleWord(true);
        notes.setOpaque(true); notes.setBackground(ThemeManager.chrome());
        notes.setBorder(new EmptyBorder(10, 10, 10, 10));
        JScrollPane noteScroll = new JScrollPane(notes);
        noteScroll.setBorder(BorderFactory.createLineBorder(ThemeManager.seam()));
        release.add(noteScroll, BorderLayout.CENTER);
        body.add(release);
        root.add(body, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(12, 0));
        footer.setOpaque(false);
        JLabel warning = new JLabel(tr("La aplicación se cerrará automáticamente al iniciar la instalación."),
                IconFactory.of(IconFactory.Kind.INFO, 16), JLabel.LEADING);
        warning.setForeground(ThemeManager.muted());
        footer.add(warning, BorderLayout.CENTER);
        JButton history = new JButton(tr("Historial de versiones…"), IconFactory.of(IconFactory.Kind.HISTORY, 15));
        history.putClientProperty("JButton.buttonType", "toolBarButton");
        history.addActionListener(e -> { dialog.dispose(); showVersionHistory(); });
        footer.add(history, BorderLayout.WEST);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        JButton install = new JButton(tr("Actualizar"));
        UiDesign.primaryAction(install, IconFactory.Kind.UPDATE);
        JButton close = new JButton(tr("Cerrar"));
        // Treat installation as the primary dialog action.  This keeps the
        // same accent fill in the normal, hover and keyboard-focus states;
        // it must not become a pale button with white text when the pointer
        // leaves it.
        dialog.getRootPane().setDefaultButton(install);
        close.addActionListener(e -> dialog.dispose());
        install.addActionListener(e -> { dialog.dispose(); downloadAndInstall(update); });
        actions.add(install); actions.add(close);
        footer.add(actions, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);
        dialog.setContentPane(root);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setSize(720, 430);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private void showVersionHistory() {
        JDialog dialog = new JDialog(this, tr("Historial de versiones"), Dialog.ModalityType.APPLICATION_MODAL);
        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBorder(new EmptyBorder(16, 18, 14, 18));
        root.setBackground(ThemeManager.surface());
        JLabel heading = new JLabel(tr("Historial de versiones"), IconFactory.of(IconFactory.Kind.HISTORY, 20), JLabel.LEADING);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, 17f));
        root.add(heading, BorderLayout.NORTH);

        List<VersionHistory.Entry> entries = VersionHistory.load();
        DefaultListModel<VersionHistory.Entry> model = new DefaultListModel<>();
        entries.forEach(model::addElement);
        JList<VersionHistory.Entry> versions = new JList<>(model);
        versions.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        versions.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                     boolean selected, boolean focused) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focused);
                if (value instanceof VersionHistory.Entry entry) {
                    label.setText(entry.heading());
                    label.setBorder(new EmptyBorder(8, 9, 8, 9));
                }
                return label;
            }
        });
        JScrollPane versionScroll = new JScrollPane(versions);
        versionScroll.setPreferredSize(new Dimension(245, 300));

        JTextArea details = new JTextArea();
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        details.setOpaque(false);
        details.setBorder(new EmptyBorder(5, 8, 5, 8));
        JScrollPane detailScroll = new JScrollPane(details);
        detailScroll.setBorder(BorderFactory.createLineBorder(ThemeManager.seam()));
        detailScroll.getViewport().setOpaque(false);
        detailScroll.setOpaque(false);
        JPanel content = new JPanel(new BorderLayout(12, 0));
        content.setOpaque(false);
        content.add(versionScroll, BorderLayout.WEST);
        content.add(detailScroll, BorderLayout.CENTER);
        root.add(content, BorderLayout.CENTER);

        JLabel status = new JLabel(entries.isEmpty() ? tr("No hay historial disponible en este paquete.")
                : tr("Selecciona una versión para ver sus novedades."));
        status.setForeground(ThemeManager.muted());
        JButton close = new JButton(tr("Cerrar"));
        close.addActionListener(e -> dialog.dispose());
        JPanel footer = new JPanel(new BorderLayout(8, 0));
        footer.setOpaque(false);
        footer.add(status, BorderLayout.CENTER);
        JPanel closePanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        closePanel.setOpaque(false);
        closePanel.add(close);
        footer.add(closePanel, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);
        versions.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            VersionHistory.Entry entry = versions.getSelectedValue();
            if (entry == null) return;
            StringBuilder text = new StringBuilder(entry.heading());
            if (!entry.changes().isEmpty()) {
                text.append("\n\n");
                entry.changes().forEach(change -> text.append("• ").append(change).append("\n"));
            }
            details.setText(text.toString());
            details.setCaretPosition(0);
            status.setText(entry.changes().size() + tr(" novedades registradas."));
        });
        if (!entries.isEmpty()) versions.setSelectedIndex(0);
        dialog.setContentPane(root);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setSize(780, 500);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private void addUpdateFact(JPanel panel, GridBagConstraints base, String label, String value) {
        GridBagConstraints constraints = (GridBagConstraints) base.clone();
        constraints.gridy = panel.getComponentCount();
        JPanel row = new JPanel(new BorderLayout(6, 2));
        row.setOpaque(false);
        JLabel key = new JLabel(label);
        key.setForeground(ThemeManager.muted());
        JLabel text = new JLabel(value);
        text.setFont(text.getFont().deriveFont(Font.BOLD));
        row.add(key, BorderLayout.NORTH);
        row.add(text, BorderLayout.CENTER);
        panel.add(row, constraints);
    }

    private JPanel buildWorkspaceEmpty() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBackground(ThemeManager.workspace());
        JPanel card = new JPanel(new GridBagLayout());
        card.setBorder(new EmptyBorder(22, 28, 22, 28));
        card.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints(); c.insets = new Insets(5, 5, 5, 5); c.gridx = 0; c.gridy = 0;
        JLabel title = UiLanguage.label("Área de trabajo cerrada");
        title.setIcon(IconFactory.of(IconFactory.Kind.SQL, 22));
        title.setFont(title.getFont().deriveFont(Font.BOLD, 16f)); card.add(title, c);
        c.gridy++; JPanel actions = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 4)); actions.setOpaque(false);
        JButton open = UiLanguage.button("Abrir área de trabajo");
        open.setIcon(IconFactory.of(IconFactory.Kind.SQL, 16));
        JButton create = UiLanguage.button("Nueva consulta");
        create.setIcon(IconFactory.of(IconFactory.Kind.ADD, 16));
        open.addActionListener(e -> setWorkspaceVisible(true));
        create.addActionListener(e -> openNewWorkspaceQuery());
        actions.add(open); actions.add(create); card.add(actions, c);
        panel.add(card); return panel;
    }

    private void openNewWorkspaceQuery() {
        queryPanel.openNewQuery("");
    }

    private JButton createRepositorySelector() {
        JButton selector = new JButton();
        selector.setFocusable(true);
        selector.setBorder(new EmptyBorder(3, 8, 3, 4));
        selector.putClientProperty("JButton.buttonType", "toolBarButton");
        selector.setIcon(IconFactory.of(IconFactory.Kind.HISTORY, 15));
        selector.addActionListener(e -> showRepositorySwitcher());
        repositorySelector = selector;
        updateRepositorySelector();
        return selector;
    }

    private void updateRepositorySelector() {
        if (repositorySelector == null) return;
        SqlProjectPanel active = activeSqlProject();
        String label = active == null ? tr("Seleccionar repositorio") : active.projectName();
        repositorySelector.setText(queryToolbarActive() ? "" : label);
        repositorySelector.getAccessibleContext().setAccessibleName(label);
        repositorySelector.setToolTipText(active == null ? tr("Cambiar o abrir un repositorio Git") : active.root().toString());
    }

    private boolean queryToolbarActive() {
        return workspaceTabs.isVisible() && queryPanel.workspaceQuerySelected();
    }

    private void refreshToolbarContext() {
        if (toolbarModes != null) {
            ((CardLayout) toolbarModes.getLayout()).show(toolbarModes, queryToolbarActive() ? "sql" : "workspace");
        }
        updateRepositorySelector();
    }

    private record RepositoryChoice(String label, Path path, SqlProjectPanel panel, boolean active) {
        @Override public String toString() { return label; }
    }

    /** Opens a searchable picker with active workspaces and recently opened repositories. */
    private void showRepositorySwitcher() {
        JTextField filter = new JTextField();
        filter.putClientProperty("JTextField.placeholderText", tr("Filtrar repositorios"));
        DefaultListModel<RepositoryChoice> model = new DefaultListModel<>();
        JList<RepositoryChoice> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((j, value, index, selected, focus) -> {
            JLabel row = new JLabel(value.label(), IconFactory.of(value.active() ? IconFactory.Kind.CONNECT : IconFactory.Kind.FOLDER, 16), JLabel.LEADING);
            row.setBorder(new EmptyBorder(7, 9, 7, 9));
            if (selected) { row.setOpaque(true); row.setBackground(ThemeManager.color(0xE8E6F8, 0x3E3E42)); }
            return row;
        });
        List<RepositoryChoice> choices = repositoryChoices();
        Runnable reload = () -> {
            String needle = filter.getText().trim().toLowerCase(Locale.ROOT);
            model.clear();
            for (RepositoryChoice choice : choices) {
                if (needle.isBlank() || choice.label().toLowerCase(Locale.ROOT).contains(needle)
                        || choice.path().toString().toLowerCase(Locale.ROOT).contains(needle)) model.addElement(choice);
            }
            if (!model.isEmpty()) list.setSelectedIndex(0);
        };
        filter.getDocument().addDocumentListener(new DocumentListener() {
            private void changed() { reload.run(); }
            @Override public void insertUpdate(DocumentEvent e) { changed(); }
            @Override public void removeUpdate(DocumentEvent e) { changed(); }
            @Override public void changedUpdate(DocumentEvent e) { changed(); }
        });
        JButton select = new JButton(tr("Abrir"), IconFactory.of(IconFactory.Kind.CONNECT, 15));
        JButton more = new JButton(IconFactory.of(IconFactory.Kind.SETTINGS, 15));
        more.setToolTipText(tr("Más opciones de repositorio"));
        JPopupMenu menu = new JPopupMenu();
        menu.add(toolMenuItem("Clonar repositorio…", IconFactory.Kind.FOLDER, 0, 0, () -> { closeDialog(more); cloneGitRepository(); }));
        menu.add(toolMenuItem("Crear repositorio local…", IconFactory.Kind.ADD, 0, 0, () -> { closeDialog(more); createGitRepository(); }));
        menu.add(toolMenuItem("Abrir repositorio local…", IconFactory.Kind.FOLDER, 0, 0, () -> { closeDialog(more); openSqlProject(false); }));
        more.addActionListener(e -> menu.show(more, 0, more.getHeight()));
        JPanel top = new JPanel(new BorderLayout(5, 0)); top.add(filter, BorderLayout.CENTER); top.add(more, BorderLayout.EAST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0)); buttons.add(select);
        JPanel content = new JPanel(new BorderLayout(8, 8)); content.setBorder(new EmptyBorder(10, 10, 10, 10));
        content.add(top, BorderLayout.NORTH); content.add(new JScrollPane(list), BorderLayout.CENTER); content.add(buttons, BorderLayout.SOUTH);
        JDialog dialog = new JDialog(this, tr("Repositorios"), Dialog.ModalityType.MODELESS);
        select.addActionListener(e -> { RepositoryChoice choice = list.getSelectedValue(); if (choice != null) { try { openRepositoryChoice(choice); dialog.dispose(); } catch (Exception error) { showError(tr("Repositorio"), error); } } });
        list.addMouseListener(new MouseAdapter() { @Override public void mouseClicked(MouseEvent e) { if (e.getClickCount() == 2) select.doClick(); } });
        dialog.setContentPane(content); dialog.setSize(430, 390); dialog.setLocationRelativeTo(repositorySelector); reload.run(); dialog.setVisible(true); filter.requestFocusInWindow();
    }

    private static void closeDialog(Component component) { Window window = SwingUtilities.getWindowAncestor(component); if (window != null) window.dispose(); }

    private List<RepositoryChoice> repositoryChoices() {
        List<RepositoryChoice> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Component component : workspaceTabs.getComponents()) if (component instanceof SqlProjectPanel project) {
            Path path = project.root().toAbsolutePath().normalize(); seen.add(path.toString().toLowerCase(Locale.ROOT));
            result.add(new RepositoryChoice(project.projectName(), path, project, true));
        }
        String recent = AppSettings.get("sqlProject.recentPaths", "");
        for (String raw : recent.split("\\|")) { if (raw.isBlank()) continue; try {
            Path path = Path.of(raw).toAbsolutePath().normalize(); String key = path.toString().toLowerCase(Locale.ROOT);
            if (seen.add(key) && Files.isDirectory(path)) result.add(new RepositoryChoice(path.getFileName() == null ? path.toString() : path.getFileName().toString(), path, null, false));
        } catch (Exception ignored) {} }
        return result;
    }

    private void openRepositoryChoice(RepositoryChoice choice) throws Exception {
        if (choice.panel() != null) workspaceTabs.setSelectedComponent(choice.panel());
        else openSqlProjectService(SqlProjectService.open(choice.path()));
        updateRepositorySelector();
    }

    private void rememberRepository(Path path) {
        if (path == null) return;
        String value = path.toAbsolutePath().normalize().toString();
        LinkedHashSet<String> paths = new LinkedHashSet<>(); paths.add(value);
        for (String raw : AppSettings.get("sqlProject.recentPaths", "").split("\\|")) if (!raw.isBlank() && !raw.equalsIgnoreCase(value)) paths.add(raw);
        AppSettings.put("sqlProject.recentPaths", paths.stream().limit(12).collect(java.util.stream.Collectors.joining("|")));
    }

    /** VS Code-style explorer shell: a compact vertical handle controls the navigator. */
    private JPanel buildExplorerShell() {
        JPanel shell = new JPanel(new BorderLayout(0, 0));
        shell.setBackground(ThemeManager.chrome());
        navigatorBody.setBackground(ThemeManager.surface());
        navigatorEmpty.setBackground(ThemeManager.surface());
        explorerToggle = new JButton(IconFactory.of(IconFactory.Kind.OBJECTS, 17));
        explorerToggle.setFocusable(false);
        explorerToggle.setPreferredSize(new Dimension(31, 0));
        explorerToggle.setMinimumSize(new Dimension(31, 0));
        explorerToggle.setMaximumSize(new Dimension(31, Integer.MAX_VALUE));
        explorerToggle.putClientProperty("JButton.buttonType", "toolBarButton");
        explorerToggle.setBorder(new EmptyBorder(8, 5, 8, 5));
        explorerToggle.setToolTipText(tr("Ocultar explorador (Ctrl+B)"));
        explorerToggle.addActionListener(e -> toggleExplorer());
        JPanel handle = new JPanel(new BorderLayout());
        handle.setOpaque(true);
        handle.setBackground(ThemeManager.chrome());
        handle.setPreferredSize(new Dimension(0, 0));
        explorerVerticalTab = new VerticalExplorerTab();
        explorerVerticalTab.setVisible(false);
        explorerVerticalTab.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { setExplorerVisible(!explorerVisible); }
        });
        handle.add(explorerToggle, BorderLayout.NORTH);
        handle.add(explorerVerticalTab, BorderLayout.CENTER);
        shell.add(handle, BorderLayout.WEST);
        navigatorEmpty.setBorder(new EmptyBorder(12, 10, 12, 10));
        JLabel emptyLabel = new JLabel("<html><div style='text-align:center'><b>Explorador colapsado</b><br>Activa Conexiones u Objetos desde la barra superior.</div></html>", SwingConstants.CENTER);
        emptyLabel.setIcon(IconFactory.of(IconFactory.Kind.OBJECTS, 24));
        navigatorEmpty.add(emptyLabel, BorderLayout.CENTER);
        navigatorBody.add(navigator, "tabs");
        navigatorBody.add(navigatorEmpty, "empty");
        navigatorHeader = buildNavigatorHeader();
        shell.add(navigatorHeader, BorderLayout.NORTH);
        shell.add(navigatorBody, BorderLayout.CENTER);
        installNavigatorTabs();
        return shell;
    }

    /** Compact SSMS-style controls: each explorer tab can be collapsed independently. */
    private JComponent buildNavigatorHeader() {
        JPanel header = new JPanel(new BorderLayout(4, 0));
        styleNavigatorHeader(header);
        explorerTitle = new JLabel(tr("Explorador de objetos"), IconFactory.of(IconFactory.Kind.OBJECTS, 15), JLabel.LEADING);
        explorerTitle.setFont(explorerTitle.getFont().deriveFont(Font.BOLD));
        explorerTitle.setIconTextGap(7);
        header.add(explorerTitle, BorderLayout.NORTH);
        JPanel headerActions = new JPanel(new BorderLayout(0, 0));
        headerActions.setOpaque(false);
        explorerEngineBadge = new JLabel(tr("Sin conexión"));
        explorerEngineBadge.setBorder(new EmptyBorder(0, 22, 0, 0));
        explorerEngineBadge.setForeground(ThemeManager.muted());
        explorerEngineBadge.setFont(explorerEngineBadge.getFont().deriveFont(11f));
        explorerEngineBadge.setIconTextGap(5);
        headerActions.add(explorerEngineBadge, BorderLayout.CENTER);
        JToolBar tools = new JToolBar();
        tools.setFloatable(false);
        tools.setOpaque(false);
        tools.putClientProperty("adisdb.compactToolbar", true);
        tools.setBorder(null);
        JButton options = new JButton(IconFactory.of(IconFactory.Kind.DOWN, 15));
        options.setFocusable(false);
        options.setMargin(new Insets(2, 4, 2, 4));
        options.putClientProperty("JButton.buttonType", "toolBarButton");
        options.setToolTipText(tr("Opciones del explorador"));
        options.addActionListener(e -> explorerPanelMenu(options));
        tools.add(options);
        explorerPin = new JToggleButton();
        explorerPin.setIcon(IconFactory.of(IconFactory.Kind.PIN, 15));
        explorerPin.setSelected(explorerPinned);
        explorerPin.setFocusable(false);
        explorerPin.setMargin(new Insets(2, 5, 2, 5));
        explorerPin.putClientProperty("JButton.buttonType", "toolBarButton");
        UiLanguage.tooltip(explorerPin, UiLanguage.key("Anclar explorador"));
        explorerPin.addActionListener(e -> setExplorerPinned(explorerPin.isSelected()));
        tools.add(explorerPin);
        JButton close = new JButton(IconFactory.of(IconFactory.Kind.CLOSE, 15));
        close.setFocusable(false);
        close.setMargin(new Insets(2, 4, 2, 4));
        close.putClientProperty("JButton.buttonType", "toolBarButton");
        close.setToolTipText(tr("Cerrar explorador"));
        close.addActionListener(e -> setExplorerVisible(false));
        tools.add(close);
        connectionsToggle = explorerToggleButton(tr("Conexiones"), IconFactory.Kind.CONNECTIONS);
        objectsToggle = explorerToggleButton(tr("Objetos"), IconFactory.Kind.OBJECTS);
        connectionsToggle.setSelected(connectionsVisible);
        objectsToggle.setSelected(objectsVisible);
        connectionsToggle.addActionListener(e -> { connectionsVisible = connectionsToggle.isSelected(); installNavigatorTabs(); });
        objectsToggle.addActionListener(e -> { objectsVisible = objectsToggle.isSelected(); installNavigatorTabs(); });
        headerActions.add(tools, BorderLayout.EAST);
        header.add(headerActions, BorderLayout.CENTER);
        return header;
    }

    private JToggleButton explorerToggleButton(String text, IconFactory.Kind icon) {
        JToggleButton button = new JToggleButton(tr(text), IconFactory.of(icon, 14));
        button.setFocusable(false);
        button.setToolTipText(tr("Mostrar u ocultar ") + tr(text));
        button.setMargin(new Insets(3, 5, 3, 5));
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        return button;
    }

    private void installNavigatorTabs() {
        if (navigator == null || profilesPanel == null || objectsPanel == null) return;
        Component selected = navigator.getSelectedComponent();
        navigator.removeAll();
        if (connectionsVisible) UiLanguage.addTab(navigator, new Object[]{UiLanguage.key("Conexiones")}, IconFactory.of(IconFactory.Kind.CONNECTIONS), profilesPanel);
        if (objectsVisible) UiLanguage.addTab(navigator, new Object[]{UiLanguage.key("Objetos")}, IconFactory.of(IconFactory.Kind.OBJECTS), objectsPanel);
        if (navigator.getTabCount() == 0) ((CardLayout) navigatorBody.getLayout()).show(navigatorBody, "empty");
        else {
            ((CardLayout) navigatorBody.getLayout()).show(navigatorBody, "tabs");
            if (selected != null && selected.getParent() == navigator) navigator.setSelectedComponent(selected);
            else navigator.setSelectedIndex(0);
        }
        if (connectionsToggle != null) connectionsToggle.setSelected(connectionsVisible);
        if (objectsToggle != null) objectsToggle.setSelected(objectsVisible);
        navigatorBody.revalidate(); navigatorBody.repaint();
    }

    private void explorerPanelMenu(Component invoker) {
        JPopupMenu menu = new JPopupMenu();
        JCheckBoxMenuItem connections = new JCheckBoxMenuItem(tr("Mostrar Conexiones"), connectionsVisible);
        JCheckBoxMenuItem objects = new JCheckBoxMenuItem(tr("Mostrar Objetos"), objectsVisible);
        JCheckBoxMenuItem pin = new JCheckBoxMenuItem(tr("Anclar explorador"), explorerPinned);
        connections.addActionListener(e -> { connectionsVisible = connections.isSelected(); installNavigatorTabs(); });
        objects.addActionListener(e -> { objectsVisible = objects.isSelected(); installNavigatorTabs(); });
        pin.addActionListener(e -> setExplorerPinned(pin.isSelected()));
        menu.add(pin); menu.add(connections); menu.add(objects); menu.addSeparator();
        JMenuItem docking = new JMenuItem(floatingExplorer == null ? tr("Desacoplar explorador…") : tr("Acoplar explorador"),
                IconFactory.of(floatingExplorer == null ? IconFactory.Kind.OBJECTS : IconFactory.Kind.CONNECT, 16));
        docking.addActionListener(e -> { if (floatingExplorer == null) detachExplorer(); else dockExplorer(); });
        menu.add(docking);
        JMenuItem resize = new JMenuItem(tr("Restablecer ancho del explorador"), IconFactory.of(IconFactory.Kind.REFRESH, 16));
        resize.addActionListener(e -> { explorerWidth = defaultExplorerWidth(); if (mainSplit != null && floatingExplorer == null) mainSplit.setDividerLocation(explorerWidth); });
        menu.add(resize);
        menu.addSeparator();
        JMenuItem both = new JMenuItem(tr("Mostrar ambos"));
        both.addActionListener(e -> { connectionsVisible = true; objectsVisible = true; installNavigatorTabs(); });
        menu.add(both);
        JMenuItem collapse = new JMenuItem(tr("Ocultar explorador (Ctrl+B)"));
        collapse.addActionListener(e -> toggleExplorer());
        menu.add(collapse);
        menu.show(invoker, 0, invoker.getHeight());
    }

    /** Detaches the Object Explorer into a movable/resizable SSMS-style tool window. */
    private void detachExplorer() {
        if (floatingExplorer != null || explorerShell == null || mainSplit == null) return;
        floatingExplorer = new JDialog(this, tr("Explorador de objetos"), Dialog.ModalityType.MODELESS);
        Container parent = explorerShell.getParent();
        if (parent != null) parent.remove(explorerShell);
        JPanel placeholder = new JPanel(); placeholder.setMinimumSize(new Dimension(0, 0));
        mainSplit.setLeftComponent(placeholder); mainSplit.setDividerLocation(0);
        floatingExplorer.setContentPane(explorerShell);
        floatingExplorer.setSize(Math.max(310, explorerWidth), Math.min(760, getHeight() - 100));
        floatingExplorer.setLocation(getX() + 35, getY() + 95);
        floatingExplorer.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { dockExplorer(); }
        });
        floatingExplorer.setVisible(true);
        setStatus(tr("Explorador desacoplado; puedes moverlo o cambiar su tamaño."));
    }

    private void dockExplorer() {
        if (floatingExplorer == null || mainSplit == null) return;
        explorerWidth = clampExplorerWidth(floatingExplorer.getWidth());
        floatingExplorer.setVisible(false);
        floatingExplorer.getContentPane().remove(explorerShell);
        mainSplit.setLeftComponent(explorerShell);
        mainSplit.setDividerLocation(explorerWidth);
        floatingExplorer.dispose(); floatingExplorer = null;
        setStatus(tr("Explorador acoplado."));
    }

    /** Repaints colors created by the application itself after a live theme change. */
    void refreshTheme() {
        if (navigatorHeader != null) styleNavigatorHeader(navigatorHeader);
        styleWorkspaceShells();
        if (explorerShell != null) {
            Component handle = explorerToggle == null ? null : explorerToggle.getParent();
            if (handle != null) handle.setBackground(ThemeManager.chrome());
            if (explorerEngineBadge != null) explorerEngineBadge.setForeground(ThemeManager.muted());
            if (explorerVerticalTab != null) explorerVerticalTab.repaint();
        }
        if (navigatorBody != null) navigatorBody.setBackground(ThemeManager.surface());
        if (navigatorEmpty != null) navigatorEmpty.setBackground(ThemeManager.surface());
        if (profilesPanel != null) profilesPanel.setBackground(ThemeManager.surface());
        if (objectsPanel != null) objectsPanel.setBackground(ThemeManager.surface());
        if (mainToolbarSurface != null) mainToolbarSurface.setBackground(ThemeManager.chrome());
        queryPanel.refreshTheme();
        revalidate();
        repaint();
    }

    private void styleWorkspaceShells() {
        if (workspaceHost != null) {
            workspaceHost.setBackground(ThemeManager.surface());
            workspaceHost.setBorder(BorderFactory.createLineBorder(ThemeManager.seam()));
            workspaceTabs.setBackground(ThemeManager.chrome());
        }
        if (explorerShell != null) {
            explorerShell.setBackground(ThemeManager.chrome());
            explorerShell.setBorder(BorderFactory.createLineBorder(ThemeManager.seam()));
        }
    }

    private void styleNavigatorHeader(JComponent header) {
        header.setBackground(ThemeManager.chrome());
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, ThemeManager.seam()),
                new EmptyBorder(6, 9, 6, 5)));
    }

    private void toggleExplorer() {
        if (mainSplit == null || explorerShell == null) return;
        setExplorerVisible(!explorerVisible);
    }

    private void setExplorerPinned(boolean pinned) {
        explorerPinned = pinned;
        if (explorerPin != null) explorerPin.setSelected(pinned);
        if (!pinned) setExplorerVisible(false);
        else setExplorerVisible(true);
        if (explorerVerticalTab != null) explorerVerticalTab.setToolTipText(pinned ? tr("Explorador de objetos") : tr("Mostrar explorador de objetos"));
    }

    private void setExplorerVisible(boolean visible) {
        if (mainSplit == null || explorerShell == null) return;
        if (visible && !explorerVisible) {
            explorerWidth = Math.max(250, explorerWidth);
        } else if (!visible && explorerVisible) {
            explorerWidth = clampExplorerWidth(mainSplit.getDividerLocation());
        }
        explorerVisible = visible;
        navigator.setVisible(visible);
        navigatorBody.setVisible(visible);
        if (navigatorHeader != null) navigatorHeader.setVisible(visible);
        explorerToggle.setVisible(visible);
        if (explorerVerticalTab != null) explorerVerticalTab.setVisible(!visible);
        Component handle = explorerToggle.getParent();
        if (handle instanceof JComponent component) {
            component.setPreferredSize(new Dimension(visible ? 0 : 31, 0));
            component.setBackground(ThemeManager.chrome());
        }
        explorerToggle.setToolTipText(tr(visible ? "Ocultar explorador (Ctrl+B)" : "Mostrar explorador (Ctrl+B)"));
        explorerShell.setMinimumSize(new Dimension(visible ? 260 : 31, 0));
        explorerShell.setPreferredSize(new Dimension(visible ? explorerWidth : 31, 0));
        explorerShell.setBackground(ThemeManager.chrome());
        mainSplit.setDividerLocation(visible ? explorerWidth : 31);
        explorerShell.revalidate();
        explorerShell.repaint();
    }

    /**
     * Keeps the initial explorer compact so the workspace starts with the same
     * proportions as the reference layout. Users can still drag the divider
     * whenever they need more room for the object tree.
     */
    private int defaultExplorerWidth() {
        int viewport = getWidth() > 0 ? getWidth() : 1320;
        return Math.max(260, Math.min(280, viewport / 6));
    }

    private int clampExplorerWidth(int width) {
        int viewport = getWidth() > 0 ? getWidth() : 1320;
        int maximum = Math.max(620, Math.min(900, viewport / 2));
        return Math.max(260, Math.min(maximum, width));
    }

    private void setWorkspaceVisible(boolean visible) {
        if (workspaceTabs.isVisible() == visible) return;
        if (workspaceHost != null) {
            ((CardLayout) workspaceHost.getLayout()).show(workspaceHost, visible ? "workspace" : "empty");
        }
        if (workspaceToggle != null) {
            workspaceToggle.setIcon(IconFactory.of(visible ? IconFactory.Kind.CLOSE : IconFactory.Kind.SQL, 17));
            UiLanguage.tooltip(workspaceToggle, UiLanguage.key(visible ? "Cerrar área de trabajo" : "Abrir área de trabajo"));
        }
        refreshToolbarContext();
        if (mainSplit != null) { mainSplit.revalidate(); mainSplit.repaint(); }
    }

    private JComponent buildMainToolbar() {
        JToolBar toolbar = new JToolBar();
        toolbar.setFloatable(false);
        toolbar.setOpaque(false);
        toolbar.setBorder(null);
        JButton add = UiLanguage.text(new JButton(tr("Nueva conexión")), UiLanguage.key("Nueva conexión"));
        styleToolbarButton(add, IconFactory.Kind.ADD, tr("Crear un nuevo perfil de conexión"));
        styleToolbarButton(connectButton, IconFactory.Kind.CONNECT, tr("Conectar el perfil seleccionado"));
        styleToolbarButton(disconnectButton, IconFactory.Kind.DISCONNECT, tr("Cerrar la conexión activa"));
        styleToolbarButton(refreshButton, IconFactory.Kind.REFRESH, tr("Actualizar bases, esquemas y tablas"));
        styleToolbarButton(compareButton, IconFactory.Kind.COMPARE, tr("Comparar dos bases de datos de la conexión activa"));
        JButton explorer = new JButton(IconFactory.of(IconFactory.Kind.OBJECTS, 17));
        explorer.setFocusable(false);
        explorer.setMargin(new Insets(5, 8, 5, 8));
        explorer.putClientProperty("JButton.buttonType", "toolBarButton");
        explorer.setToolTipText(tr("Mostrar u ocultar conexiones y bases (Ctrl+B)"));
        explorer.addActionListener(e -> toggleExplorer());
        workspaceToggle = new JButton(IconFactory.of(IconFactory.Kind.CLOSE, 17));
        workspaceToggle.setMargin(new Insets(5, 8, 5, 8));
        workspaceToggle.putClientProperty("JButton.buttonType", "toolBarButton");
        UiLanguage.tooltip(workspaceToggle, UiLanguage.key("Cerrar área de trabajo"));
        workspaceToggle.addActionListener(e -> setWorkspaceVisible(!workspaceTabs.isVisible()));
        add.addActionListener(e -> newConnection());
        connectButton.addActionListener(e -> connectSelected());
        disconnectButton.addActionListener(e -> disconnect());
        refreshButton.addActionListener(e -> refreshObjects());
        compareButton.addActionListener(e -> compareSchemas());
        toolbar.add(add);
        toolbar.addSeparator();
        toolbar.add(connectButton);
        toolbar.add(disconnectButton);
        toolbar.addSeparator();
        toolbar.add(refreshButton);
        toolbar.addSeparator();
        toolbar.add(compareButton);
        toolbar.addSeparator();
        toolbar.add(explorer);
        var connections = UiLanguage.button("Conexiones");
        connections.setName("sqlConnectionsMenu");
        styleToolbarButton(connections, IconFactory.Kind.DOWN, tr("Abrir acciones de conexión y del explorador"));
        connections.setHorizontalTextPosition(SwingConstants.LEADING);
        connections.setFocusable(true);
        connections.addActionListener(event -> {
            var popup = new JPopupMenu();
            addToolbarProxy(popup, add, "Nueva conexión");
            addToolbarProxy(popup, connectButton, "Conectar");
            addToolbarProxy(popup, disconnectButton, "Desconectar");
            popup.addSeparator();
            addToolbarProxy(popup, refreshButton, "Actualizar objetos");
            addToolbarProxy(popup, compareButton, "Comparar esquemas");
            popup.addSeparator();
            addToolbarProxy(popup, explorer, "Mostrar u ocultar el explorador");
            addToolbarProxy(popup, workspaceToggle, "Cerrar área de trabajo");
            popup.show(connections, 0, connections.getHeight());
        });
        var sql = new JPanel(new BorderLayout(8, 0));
        sql.setOpaque(false);
        sql.setName("sqlToolbarContext");
        sql.add(connections, BorderLayout.WEST);
        sql.add(queryPanel.takeCommandBar(), BorderLayout.CENTER);
        toolbarModes = new JPanel(new CardLayout());
        toolbarModes.setOpaque(false);
        toolbarModes.add(toolbar, "workspace");
        toolbarModes.add(sql, "sql");

        var utility = new JToolBar();
        utility.setFloatable(false);
        utility.setOpaque(false);
        utility.setBorder(null);
        utility.add(workspaceToggle);
        JButton appearance = new JButton(IconFactory.of(IconFactory.Kind.SETTINGS, 17));
        UiLanguage.tooltip(appearance, UiLanguage.key("Idioma y apariencia"));
        appearance.addActionListener(e -> PreferencesDialog.show(this));
        utility.add(appearance);
        utility.addSeparator();
        if (repositorySelector == null) repositorySelector = createRepositorySelector();
        utility.add(repositorySelector);
        utility.addSeparator();
        operationsButton.setIcon(IconFactory.of(IconFactory.Kind.HISTORY,16));operationsButton.addActionListener(e->openOperations());operationsButton.setFocusable(false);utility.add(operationsButton);
        busyBar.setIndeterminate(true);
        busyBar.setPreferredSize(new Dimension(64, 14));
        busyBar.setMaximumSize(new Dimension(64, 14));
        busyBar.setVisible(false);
        utility.add(busyBar);
        mainToolbarSurface = new JPanel(new BorderLayout(6, 0));
        mainToolbarSurface.setName("mainToolbarSurface");
        mainToolbarSurface.setBackground(ThemeManager.chrome());
        mainToolbarSurface.setBorder(new EmptyBorder(4, 8, 4, 8));
        mainToolbarSurface.add(toolbarModes, BorderLayout.CENTER);
        mainToolbarSurface.add(utility, BorderLayout.EAST);
        return mainToolbarSurface;
    }

    private static void addToolbarProxy(JPopupMenu popup, AbstractButton action, String title) {
        var menuItem = new JMenuItem(tr(title), action.getIcon());
        menuItem.setEnabled(action.isEnabled());
        menuItem.addActionListener(event -> action.doClick(0));
        popup.add(menuItem);
    }

    private JComponent buildProfilesPanel() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setBackground(ThemeManager.surface());
        panel.setBorder(new EmptyBorder(10, 10, 10, 10));
        profileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        profileList.setFixedCellHeight(52);
        profileList.setCellRenderer(new ProfileRenderer());
        profileList.putClientProperty("List.selectionArc", 10);
        panel.add(new JScrollPane(profileList), BorderLayout.CENTER);
        JPanel actions = new JPanel(new GridLayout(1, 3, 5, 0));
        JButton add = UiLanguage.text(new JButton(tr("Nueva")), UiLanguage.key("Nueva"));
        JButton edit = UiLanguage.text(new JButton(tr("Editar")), UiLanguage.key("Editar"));
        JButton delete = UiLanguage.text(new JButton(tr("Eliminar")), UiLanguage.key("Eliminar"));
        add.setIcon(IconFactory.of(IconFactory.Kind.ADD, 16));
        edit.setIcon(IconFactory.of(IconFactory.Kind.EDIT, 16));
        delete.setIcon(IconFactory.of(IconFactory.Kind.DELETE, 16));
        for (JButton button : List.of(add, edit, delete)) {
            button.setMargin(new Insets(5, 4, 5, 4));
            button.setIconTextGap(5);
        }
        add.addActionListener(e -> newConnection());
        edit.addActionListener(e -> editSelected());
        delete.addActionListener(e -> deleteSelected());
        actions.add(add);
        actions.add(edit);
        actions.add(delete);
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private JComponent buildObjectsPanel() {
        JPanel panel = new JPanel(new BorderLayout(5, 5));
        panel.setBackground(ThemeManager.surface());
        panel.setBorder(new EmptyBorder(10, 10, 10, 10));
        UiLanguage.placeholder(objectSearch, "Buscar objetos en la base activa…");
        objectSearch.putClientProperty("JTextField.leadingIcon", IconFactory.of(IconFactory.Kind.SEARCH, 16));
        JButton clearSearch = new JButton();
        clearSearch.setIcon(IconFactory.of(IconFactory.Kind.CLOSE, 15));
        UiLanguage.tooltip(clearSearch, UiLanguage.key("Limpiar búsqueda (Esc)"));
        clearSearch.setFocusable(false);
        clearSearch.setBorderPainted(false);
        clearSearch.setContentAreaFilled(false);
        clearSearch.setMargin(new Insets(0, 5, 0, 5));
        clearSearch.setVisible(false);
        clearSearch.addActionListener(e -> { objectSearch.setText(""); objectSearch.requestFocusInWindow(); });
        objectSearch.putClientProperty("JTextField.trailingComponent", clearSearch);
        Action clearSearchAction = new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { objectSearch.setText(""); objectSearch.requestFocusInWindow(); }
        };
        objectSearch.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "clear-object-search");
        objectSearch.getActionMap().put("clear-object-search", clearSearchAction);
        UiLanguage.tooltip(objectSearch, UiLanguage.key("Busca tablas, vistas, procedimientos, funciones, triggers y eventos en la base seleccionada"));
        panel.add(objectSearch, BorderLayout.NORTH);
        objectCenter.add(new JScrollPane(objectTree), "tree");
        searchResults.setCellRenderer(new SearchResultRenderer());
        searchResults.setFixedCellHeight(42);
        searchResults.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        objectCenter.add(new JScrollPane(searchResults), "search");
        panel.add(objectCenter, BorderLayout.CENTER);
        javax.swing.Timer searchTimer = new javax.swing.Timer(280, e -> searchObjects());
        searchTimer.setRepeats(false);
        objectSearch.getDocument().addDocumentListener(new DocumentListener() {
            private void changed() {
                clearSearch.setVisible(!objectSearch.getText().isBlank());
                if (objectSearch.getText().isBlank()) {
                    searchTimer.stop();
                    searchResultModel.clear();
                    objectCards.show(objectCenter, "tree");
                } else {
                    objectCards.show(objectCenter, "search");
                    searchTimer.restart();
                }
            }
            @Override public void insertUpdate(DocumentEvent e) { changed(); }
            @Override public void removeUpdate(DocumentEvent e) { changed(); }
            @Override public void changedUpdate(DocumentEvent e) { changed(); }
        });
        searchResults.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                SchemaItem selected = searchResults.getSelectedValue();
                if (e.getClickCount() == 2 && selected != null
                        && !selected.name().equals(tr("Buscando…")) && !selected.name().equals(tr("Sin resultados"))
                        && !selected.name().equals(tr("Error al buscar"))) {
                    if (selected.kind() == SchemaItem.Kind.TABLE || selected.kind() == SchemaItem.Kind.VIEW) {
                        openTable(session, selected, selected.kind()==SchemaItem.Kind.TABLE?TableWorkbenchPanel.COLUMNS:TableWorkbenchPanel.DATA);
                    } else if (isProgrammableObject(selected.kind())) {
                        openDefinition(session, selected);
                    }
                }
            }
        });
        searchResults.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "clear-object-search");
        searchResults.getActionMap().put("clear-object-search", clearSearchAction);
        JButton refresh = UiLanguage.text(new JButton(tr("Actualizar")), UiLanguage.key("Actualizar"));
        refresh.setIcon(IconFactory.of(IconFactory.Kind.REFRESH, 16));
        refresh.addActionListener(e -> refreshObjects());
        connectionCountLabel = UiLanguage.text(new JLabel(), UiLanguage.key("Conexiones: 0"));
        connectionCountLabel.setIcon(IconFactory.of(IconFactory.Kind.CONNECTIONS, 15));
        connectionCountLabel.setIconTextGap(5);
        connectionCountLabel.setBorder(new EmptyBorder(2, 2, 2, 2));
        JPanel footer = new JPanel(new BorderLayout(8, 0));
        footer.setOpaque(false);
        footer.add(connectionCountLabel, BorderLayout.WEST);
        footer.add(refresh, BorderLayout.EAST);
        panel.add(footer, BorderLayout.SOUTH);
        updateConnectionCountLabel();
        return panel;
    }

    private JMenuBar buildMenu() {
        var menuLayout = new com.nexodb.reporting.ui.WrapLayout();
        menuLayout.setHgap(0);
        menuLayout.setVgap(0);
        JMenuBar bar = new JMenuBar() {
            @Override public Dimension getPreferredSize() {
                if (getLayout() != menuLayout) return super.getPreferredSize();
                return menuLayout.preferredLayoutSize(this, Math.max(0, MainFrame.this.getRootPane().getWidth()));
            }
        };
        bar.setLayout(menuLayout);
        JMenu file = UiLanguage.text(new JMenu(tr("Archivo")), UiLanguage.key("Archivo"));
        file.setIcon(IconFactory.of(IconFactory.Kind.FOLDER, 16));
        JMenuItem newConnection = UiLanguage.text(new JMenuItem(tr("Nueva conexión…")), UiLanguage.key("Nueva conexión…"));
        JMenuItem connect = UiLanguage.text(new JMenuItem(tr("Conectar")), UiLanguage.key("Conectar"));
        JMenuItem disconnect = UiLanguage.text(new JMenuItem(tr("Desconectar")), UiLanguage.key("Desconectar"));
        JMenuItem exit = UiLanguage.text(new JMenuItem(tr("Salir")), UiLanguage.key("Salir"));
        newConnection.setIcon(IconFactory.of(IconFactory.Kind.ADD));
        connect.setIcon(IconFactory.of(IconFactory.Kind.CONNECT));
        disconnect.setIcon(IconFactory.of(IconFactory.Kind.DISCONNECT));
        exit.setIcon(IconFactory.of(IconFactory.Kind.EXIT));
        newConnection.addActionListener(e -> newConnection());
        connect.addActionListener(e -> connectSelected());
        disconnect.addActionListener(e -> disconnect());
        exit.addActionListener(e -> exitApplication());
        file.add(newConnection);
        file.add(connect);
        file.add(disconnect);
        file.addSeparator();
        file.add(toolMenuItem("Nueva consulta",IconFactory.Kind.ADD,KeyEvent.VK_T,KeyEvent.CTRL_DOWN_MASK,this::openNewWorkspaceQuery));
        file.add(toolMenuItem("Abrir archivo SQL…",IconFactory.Kind.FOLDER,KeyEvent.VK_O,KeyEvent.CTRL_DOWN_MASK,queryPanel::openSqlFile));
        file.add(toolMenuItem("Guardar consulta SQL…",IconFactory.Kind.SAVE,KeyEvent.VK_S,KeyEvent.CTRL_DOWN_MASK,()->queryPanel.saveSqlFile(false)));
        file.add(toolMenuItem("Guardar SQL como…",IconFactory.Kind.SAVE,KeyEvent.VK_S,KeyEvent.CTRL_DOWN_MASK|KeyEvent.SHIFT_DOWN_MASK,()->queryPanel.saveSqlFile(true)));
        file.addSeparator();
        file.add(toolMenuItem("Nuevo proyecto SQL…",IconFactory.Kind.ADD,0,0,()->openSqlProject(true)));
        file.add(toolMenuItem("Abrir proyecto SQL…",IconFactory.Kind.FOLDER,0,0,()->openSqlProject(false)));
        file.addSeparator();
        file.add(exit);

        JMenu git=UiLanguage.text(new JMenu(tr("Git")),UiLanguage.key("Git"));
        git.setIcon(IconFactory.of(IconFactory.Kind.HISTORY,16));
        JMenu start=UiLanguage.text(new JMenu(tr("Empezar con Git")),UiLanguage.key("Empezar con Git"));
        start.setIcon(IconFactory.of(IconFactory.Kind.ADD,16));
        start.add(toolMenuItem("Clonar repositorio…",IconFactory.Kind.FOLDER,0,0,this::cloneGitRepository));
        start.add(toolMenuItem("Crear repositorio local…",IconFactory.Kind.ADD,0,0,this::createGitRepository));
        start.add(toolMenuItem("Abrir repositorio local…",IconFactory.Kind.FOLDER,0,0,()->openSqlProject(false)));
        git.add(start);
        git.add(gitActionItem("Conectar cuenta GitHub…",IconFactory.Kind.CONNECT,p->p.gitGithubLoginAction()));
        git.add(gitActionItem("Crear repositorio remoto GitHub…",IconFactory.Kind.ADD,p->p.gitCreateGithubAction()));
        git.addSeparator();
        JMenu local=UiLanguage.text(new JMenu(tr("Repositorios locales")),UiLanguage.key("Repositorios locales"));
        local.add(toolMenuItem("Abrir repositorio local…",IconFactory.Kind.FOLDER,0,0,()->openSqlProject(false)));
        String lastRepository=AppSettings.get("sqlProject.lastPath","");
        if(!lastRepository.isBlank())local.add(toolMenuItem("Abrir último repositorio",IconFactory.Kind.REFRESH,0,0,()->openLastGitRepository(lastRepository)));
        git.add(local);git.addSeparator();
        JMenu commitMenu=UiLanguage.text(new JMenu(tr("Commit o stash")),UiLanguage.key("Commit o stash"));
        commitMenu.add(gitActionItem("Commit…",IconFactory.Kind.SAVE,p->p.gitCommitAction()));
        commitMenu.add(gitActionItem("Guardar cambios temporalmente (stash)",IconFactory.Kind.SAVE,p->p.gitStashSaveAction()));
        commitMenu.add(gitActionItem("Restaurar stash",IconFactory.Kind.REFRESH,p->p.gitStashPopAction()));
        git.add(commitMenu);
        git.add(gitActionItem("Recuperar cambios (Pull)",IconFactory.Kind.REFRESH,p->p.gitPullAction()));
        git.add(gitActionItem("Enviar cambios (Push)",IconFactory.Kind.CONNECT,p->p.gitPushAction()));
        git.add(gitActionItem("Sincronizar (Pull + Push)",IconFactory.Kind.COMPARE,p->p.gitSyncAction()));
        git.addSeparator();
        git.add(gitActionItem("Nueva rama…",IconFactory.Kind.ADD,p->p.gitNewBranchAction()));
        git.add(gitActionItem("Ver historial de ramas",IconFactory.Kind.HISTORY,p->p.gitHistoryAction()));
        git.add(gitActionItem("Administrar ramas…",IconFactory.Kind.SETTINGS,p->p.gitManageBranchesAction()));
        git.add(gitActionItem("Revisar fusión…",IconFactory.Kind.COMPARE,p->p.gitReviewMergeAction()));
        git.add(gitActionItem("Resolver conflictos…",IconFactory.Kind.EDIT,p->p.gitResolveConflictsAction()));
        git.addSeparator();
        git.add(gitActionItem("Abrir consola Git",IconFactory.Kind.SQL,p->p.gitConsoleAction()));
        git.add(gitActionItem("Identidad Git…",IconFactory.Kind.USER,p->p.gitIdentityAction()));
        git.add(toolMenuItem("Configuración global de Git…",IconFactory.Kind.SETTINGS,0,0,()->PreferencesDialog.showGit(this)));
        git.add(gitActionItem("Configuración del repositorio…",IconFactory.Kind.SETTINGS,p->p.gitRemoteAction()));
        git.add(gitActionItem("Automatización del proyecto…",IconFactory.Kind.SETTINGS,p->p.gitAutomationAction()));
        git.add(toolMenuItem("Guardar consulta activa en Git…",IconFactory.Kind.SAVE,0,0,this::saveActiveQueryToGit));
        git.add(toolMenuItem("Guardar todas las consultas en el proyecto…",IconFactory.Kind.SAVE,0,0,this::saveAllQueriesToGit));

        JMenu edit=UiLanguage.text(new JMenu(tr("Editar")),UiLanguage.key("Editar"));
        edit.add(toolMenuItem("Deshacer",IconFactory.Kind.ROLLBACK,KeyEvent.VK_Z,KeyEvent.CTRL_DOWN_MASK,queryPanel::undoCurrent));
        edit.add(toolMenuItem("Rehacer",IconFactory.Kind.REFRESH,KeyEvent.VK_Y,KeyEvent.CTRL_DOWN_MASK,queryPanel::redoCurrent));

        JMenu database = UiLanguage.text(new JMenu(tr("Base de datos")), UiLanguage.key("Base de datos"));
        database.setIcon(IconFactory.of(IconFactory.Kind.DATABASE, 16));
        JMenuItem users = UiLanguage.text(new JMenuItem(tr("Administrar usuarios…"), IconFactory.of(IconFactory.Kind.USER)), UiLanguage.key("Administrar usuarios…"));
        JMenuItem refreshObjects = UiLanguage.text(new JMenuItem(tr("Actualizar objetos"), IconFactory.of(IconFactory.Kind.REFRESH)), UiLanguage.key("Actualizar objetos"));
        users.addActionListener(e -> manageUsers());
        refreshObjects.addActionListener(e -> refreshObjects());
        database.add(users);
        database.add(toolMenuItem("Administración específica del motor",IconFactory.Kind.SETTINGS,0,0,this::openEngineAdministration));
        JMenuItem backupSql=UiLanguage.text(new JMenuItem(tr("Respaldo SQL…"),IconFactory.of(IconFactory.Kind.EXPORT)),UiLanguage.key("Respaldo SQL…"));
        JMenuItem importSql=UiLanguage.text(new JMenuItem(tr("Importar / restaurar SQL…"),IconFactory.of(IconFactory.Kind.DATABASE)),UiLanguage.key("Importar / restaurar SQL…"));
        backupSql.addActionListener(e->transferSql(false,session,null));importSql.addActionListener(e->transferSql(true,session,null));
        database.add(backupSql);database.add(importSql);
        database.addSeparator();
        database.add(refreshObjects);

        JMenu comparison = UiLanguage.text(new JMenu(tr("Comparación")), UiLanguage.key("Comparación"));
        comparison.setIcon(IconFactory.of(IconFactory.Kind.COMPARE, 16));
        JMenuItem compareSchemas = UiLanguage.text(new JMenuItem(tr("Nueva comparación de esquemas…"), IconFactory.of(IconFactory.Kind.COMPARE)), UiLanguage.key("Nueva comparación de esquemas…"));
        JMenuItem compareData = UiLanguage.text(new JMenuItem(tr("Nueva comparación de datos…"), IconFactory.of(IconFactory.Kind.TABLE)), UiLanguage.key("Nueva comparación de datos…"));
        compareSchemas.addActionListener(e -> compareSchemas());
        compareData.addActionListener(e -> compareData());
        comparison.add(compareSchemas);
        comparison.add(compareData);
        comparison.add(toolMenuItem("Comparar tablas o consultas…", IconFactory.Kind.COMPARE, 0, 0, this::compareMappedData));

        JMenu query = UiLanguage.text(new JMenu(tr("Consulta")), UiLanguage.key("Consulta"));
        query.setIcon(IconFactory.of(IconFactory.Kind.SQL, 16));
        JMenuItem newQuery=UiLanguage.text(new JMenuItem(tr("Nueva consulta"),IconFactory.of(IconFactory.Kind.ADD)),UiLanguage.key("Nueva consulta"));
        newQuery.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_N,KeyEvent.CTRL_DOWN_MASK));
        newQuery.addActionListener(e -> openNewWorkspaceQuery());
        query.add(newQuery);query.addSeparator();
        query.add(toolMenuItem("Constructor visual de consultas",IconFactory.Kind.TABLE,KeyEvent.VK_K,KeyEvent.CTRL_DOWN_MASK,()->openQueryTool("builder")));
        query.add(toolMenuItem("Diseñador de esquemas",IconFactory.Kind.SCHEMA,KeyEvent.VK_D,KeyEvent.CTRL_DOWN_MASK|KeyEvent.ALT_DOWN_MASK,()->openQueryTool("designer")));
        query.add(toolMenuItem("Buscar datos",IconFactory.Kind.SEARCH,KeyEvent.VK_D,KeyEvent.CTRL_DOWN_MASK|KeyEvent.SHIFT_DOWN_MASK,()->openQueryTool("search")));
        query.add(toolMenuItem("Historial SQL",IconFactory.Kind.SQL,KeyEvent.VK_H,KeyEvent.CTRL_DOWN_MASK|KeyEvent.SHIFT_DOWN_MASK,queryPanel::showHistory));
        query.add(toolMenuItem("Renombrar consulta…",IconFactory.Kind.EDIT,KeyEvent.VK_F2,KeyEvent.ALT_DOWN_MASK,queryPanel::renameCurrentQuery));query.addSeparator();
        query.add(toolMenuItem("Fragmentos SQL…",IconFactory.Kind.ADD,KeyEvent.VK_J,KeyEvent.CTRL_DOWN_MASK,queryPanel::showSnippetLibrary));
        query.add(toolMenuItem("Renombrar identificador…",IconFactory.Kind.EDIT,KeyEvent.VK_R,KeyEvent.CTRL_DOWN_MASK|KeyEvent.ALT_DOWN_MASK,queryPanel::renameIdentifier));query.addSeparator();
        JMenuItem executeQuery = UiLanguage.text(new JMenuItem(tr("Ejecutar"), IconFactory.of(IconFactory.Kind.PLAY)), UiLanguage.key("Ejecutar"));
        executeQuery.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        executeQuery.addActionListener(e -> queryPanel.executeCurrent());
        JMenuItem cancelQuery = UiLanguage.text(new JMenuItem(tr("Cancelar"), IconFactory.of(IconFactory.Kind.STOP)), UiLanguage.key("Cancelar"));
        cancelQuery.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0));
        cancelQuery.addActionListener(e -> queryPanel.cancelCurrent());
        query.add(executeQuery);
        query.add(cancelQuery);

        JMenu power=UiLanguage.text(new JMenu(tr("Herramientas avanzadas")),UiLanguage.key("Herramientas avanzadas"));
        power.add(toolMenuItem("Sincronizar bases de datos…",IconFactory.Kind.COMPARE,KeyEvent.VK_W,KeyEvent.CTRL_DOWN_MASK|KeyEvent.ALT_DOWN_MASK,()->{
            Object[] options={tr("Comparar esquemas"),tr("Comparar datos")};int choice=JOptionPane.showOptionDialog(DialogPosition.owner(this),tr("Selecciona qué deseas comparar. El script se abrirá en una consulta nueva para revisarlo antes de ejecutar."),tr("Sincronizar bases de datos"),JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,options,options[0]);if(choice==0)compareSchemas();if(choice==1)compareData();
        }));
        power.add(toolMenuItem("Comparación visual de datos…",IconFactory.Kind.TABLE,KeyEvent.VK_Q,KeyEvent.CTRL_DOWN_MASK|KeyEvent.ALT_DOWN_MASK,this::compareData));
        power.add(toolMenuItem("Sincronizar esquemas…",IconFactory.Kind.COMPARE,KeyEvent.VK_Q,KeyEvent.CTRL_DOWN_MASK,this::compareSchemas));
        power.add(toolMenuItem("Database DevOps…",IconFactory.Kind.COMPARE,0,0,this::openDatabaseDevOps));
        power.add(toolMenuItem("Migraciones versionadas",IconFactory.Kind.HISTORY,0,0,this::openMigrations));power.addSeparator();
        power.add(toolMenuItem("Importar datos externos…",IconFactory.Kind.DATABASE,KeyEvent.VK_O,KeyEvent.CTRL_DOWN_MASK|KeyEvent.ALT_DOWN_MASK,this::importExternal));
        power.add(toolMenuItem("Calidad, enmascaramiento y datos de prueba",IconFactory.Kind.SEARCH,0,0,this::openDataQuality));
        power.add(toolMenuItem("Diccionario de datos",IconFactory.Kind.SCHEMA,0,0,this::openDataDictionary));
        power.add(toolMenuItem("Linaje y dependencias",IconFactory.Kind.DIAGRAM,0,0,this::openDataLineage));power.addSeparator();
        power.add(toolMenuItem("Explorador NoSQL nativo",IconFactory.Kind.DATABASE,0,0,()->addToolTab(tr("MongoDB y Redis"),new NativeDataExplorerPanel())));power.addSeparator();
        power.add(toolMenuItem("Colaboración y revisiones",IconFactory.Kind.HISTORY,0,0,()->addToolTab(tr("Espacio de equipo"),new TeamWorkspacePanel())));power.addSeparator();
        power.add(toolMenuItem("Programar consultas y reportes…",IconFactory.Kind.SQL,KeyEvent.VK_N,KeyEvent.CTRL_DOWN_MASK|KeyEvent.ALT_DOWN_MASK,()->openTasks(com.nexodb.db.ScheduledTasks.Kind.REPORT)));
        power.add(toolMenuItem("Respaldos programados…",IconFactory.Kind.SAVE,KeyEvent.VK_S,KeyEvent.CTRL_DOWN_MASK|KeyEvent.ALT_DOWN_MASK,()->openTasks(com.nexodb.db.ScheduledTasks.Kind.BACKUP)));
        power.add(toolMenuItem(BackupRehearsalPanel.TITLE, IconFactory.Kind.BACKUP, 0, 0,
                () -> addToolTab(tr(BackupRehearsalPanel.TITLE), new BackupRehearsalPanel())));
        power.add(toolMenuItem("Respaldos cloud y restauración de prueba…",IconFactory.Kind.SAVE,0,0,()->addToolTab(tr("Respaldos cloud"),new CloudBackupPanel())));
        power.add(toolMenuItem("Tareas programadas…",IconFactory.Kind.SETTINGS,0,0,()->openTasks(null)));power.addSeparator();
        power.add(toolMenuItem("Operaciones en segundo plano",IconFactory.Kind.HISTORY,0,0,this::openOperations));
        power.add(toolMenuItem("Monitor de sesiones y bloqueos",IconFactory.Kind.DATABASE,0,0,this::openServerMonitor));
        power.add(toolMenuItem("Auditoría local segura",IconFactory.Kind.HISTORY,0,0,this::openAudit));power.addSeparator();
        power.add(toolMenuItem("Reconstruir autocompletado",IconFactory.Kind.REFRESH,0,0,()->{queryPanel.refreshCompletions();setStatus(tr("Autocompletado actualizado."));}));

        JMenu reporting=UiLanguage.text(new JMenu(),UiLanguage.key("Reportería"));
        reporting.add(toolMenuItem("Diseñador de reportes",IconFactory.Kind.TABLE,0,0,this::openReports));
        JMenu ai=UiLanguage.text(new JMenu(),UiLanguage.key("Inteligencia artificial"));
        ai.add(toolMenuItem("Asistente de IA",IconFactory.Kind.SQL,0,0,this::openAi));
        query.add(toolMenuItem("Plan de ejecución",IconFactory.Kind.DIAGRAM,KeyEvent.VK_L,KeyEvent.CTRL_DOWN_MASK,this::openPlan));

        JMenu help = UiLanguage.text(new JMenu(tr("Ayuda")), UiLanguage.key("Ayuda"));
        JMenu view = UiLanguage.text(new JMenu(com.nexodb.util.I18n.tr("Preferencias")), UiLanguage.key("Preferencias"));
        JMenuItem commandCenter = UiLanguage.text(new JMenuItem(tr("Centro de comandos…"), IconFactory.of(IconFactory.Kind.SEARCH)), UiLanguage.key("Centro de comandos…"));
        commandCenter.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_Q, KeyEvent.CTRL_DOWN_MASK));
        commandCenter.addActionListener(e -> openCommandPalette());
        JMenuItem explorer = UiLanguage.text(new JMenuItem(tr("Mostrar / ocultar explorador"), IconFactory.of(IconFactory.Kind.OBJECTS)), UiLanguage.key("Mostrar / ocultar explorador"));
        explorer.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_B, KeyEvent.CTRL_DOWN_MASK));
        explorer.addActionListener(e -> toggleExplorer());
        JMenuItem workspaceOpen = UiLanguage.text(new JMenuItem(tr("Abrir área de trabajo"), IconFactory.of(IconFactory.Kind.SQL)), UiLanguage.key("Abrir área de trabajo"));
        workspaceOpen.addActionListener(e -> setWorkspaceVisible(true));
        JMenuItem workspaceNew = UiLanguage.text(new JMenuItem(tr("Nueva área de trabajo"), IconFactory.of(IconFactory.Kind.ADD)), UiLanguage.key("Nueva área de trabajo"));
        workspaceNew.addActionListener(e -> openNewWorkspaceQuery());
        JMenuItem preferences = UiLanguage.text(new JMenuItem(com.nexodb.util.I18n.tr("Idioma y apariencia…"), IconFactory.of(IconFactory.Kind.SETTINGS)), UiLanguage.key("Idioma y apariencia…"));
        preferences.addActionListener(e -> PreferencesDialog.show(this));
        JMenuItem saveWorkspace = UiLanguage.text(new JMenuItem(tr("Guardar espacio de trabajo…"), IconFactory.of(IconFactory.Kind.SAVE)), UiLanguage.key("Guardar espacio de trabajo…"));
        saveWorkspace.addActionListener(e -> saveWorkspaceDialog());
        JMenuItem restoreWorkspace = UiLanguage.text(new JMenuItem(tr("Restaurar espacio de trabajo…"), IconFactory.of(IconFactory.Kind.REFRESH)), UiLanguage.key("Restaurar espacio de trabajo…"));
        restoreWorkspace.addActionListener(e -> restoreWorkspaceDialog());
        view.add(commandCenter);
        view.add(explorer);
        view.add(workspaceOpen);
        view.add(workspaceNew);
        view.addSeparator();
        view.add(saveWorkspace);
        view.add(restoreWorkspace);
        view.addSeparator();
        view.add(preferences);
        help.setIcon(IconFactory.of(IconFactory.Kind.INFO, 16));
        JMenuItem updates = UiLanguage.text(new JMenuItem(tr("Buscar actualizaciones…")), UiLanguage.key("Buscar actualizaciones…"));
        JMenuItem versionHistory = UiLanguage.text(new JMenuItem(tr("Historial de versiones…")), UiLanguage.key("Historial de versiones…"));
        JMenuItem updateChannel = UiLanguage.text(new JMenuItem(tr("Canal de actualizaciones (administrador)…")), UiLanguage.key("Canal de actualizaciones (administrador)…"));
        JMenuItem about = UiLanguage.text(new JMenuItem(tr("Acerca de AdisDB")), UiLanguage.key("Acerca de AdisDB"));
        updates.setIcon(IconFactory.of(IconFactory.Kind.UPDATE));
        versionHistory.setIcon(IconFactory.of(IconFactory.Kind.HISTORY));
        updateChannel.setIcon(IconFactory.of(IconFactory.Kind.SETTINGS));
        about.setIcon(IconFactory.of(IconFactory.Kind.INFO));
        updates.addActionListener(e -> checkForUpdates(true));
        versionHistory.addActionListener(e -> showVersionHistory());
        updateChannel.addActionListener(e -> configureUpdateChannel());
        about.addActionListener(e -> showAbout());
        help.add(updates);
        help.add(versionHistory);
        help.add(updateChannel);
        help.addSeparator();
        help.add(about);
        help.add(toolMenuItem("Licencia de AdisDB…",IconFactory.Kind.KEY,0,0,()->LicenseGate.show(this)));
        help.addSeparator();
        help.add(toolMenuItem("Primeros pasos", IconFactory.Kind.INFO, 0, 0, this::openGettingStarted));
        help.add(toolMenuItem("Manual de uso",IconFactory.Kind.INFO,KeyEvent.VK_F1,0,this::openManual));
        bar.add(file);
        bar.add(git);
        bar.add(edit);
        bar.add(database);
        bar.add(query);
        bar.add(comparison);
        bar.add(power);
        bar.add(reporting);
        bar.add(ai);
        bar.add(view);
        bar.add(help);
        Runnable placeMenu = () -> {
            int contentWidth = getRootPane().getWidth();
            if (contentWidth <= 0) contentWidth = getWidth();
            int menuWidth = menuLayout.preferredLayoutSize(bar, Integer.MAX_VALUE).width;
            int titleSpace = com.formdev.flatlaf.util.UIScale.scale(245);
            boolean embedded = menuWidth + titleSpace <= contentWidth;
            String property = com.formdev.flatlaf.FlatClientProperties.MENU_BAR_EMBEDDED;
            if (!Boolean.valueOf(embedded).equals(getRootPane().getClientProperty(property))) {
                getRootPane().putClientProperty(property, embedded);
            }
            bar.revalidate();
        };
        addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) { placeMenu.run(); }
        });
        // Menu captions can change at runtime when the UI language changes.
        for (Component component : bar.getComponents()) {
            component.addPropertyChangeListener("text", event -> SwingUtilities.invokeLater(placeMenu));
        }
        SwingUtilities.invokeLater(placeMenu);
        return bar;
    }

    private JMenuItem toolMenuItem(String text,IconFactory.Kind icon,int key,int modifiers,Runnable action){JMenuItem item=UiLanguage.text(new JMenuItem(tr(text),IconFactory.of(icon,16)),UiLanguage.key(text));if(key!=0)item.setAccelerator(KeyStroke.getKeyStroke(key,modifiers));item.addActionListener(e->action.run());return item;}
    private void openCommandPalette() {
        List<CommandPaletteDialog.Command> commands = List.of(
                command("Conexión", "Nueva conexión", "Crear un perfil", IconFactory.Kind.ADD, this::newConnection),
                command("Conexión", "Conectar perfil seleccionado", "Abrir sesión", IconFactory.Kind.CONNECT, this::connectSelected),
                command("Conexión", "Desconectar", "Cerrar sesión activa", IconFactory.Kind.DISCONNECT, this::disconnect),
                command("Explorador", "Mostrar u ocultar explorador", "Ctrl+B", IconFactory.Kind.OBJECTS, this::toggleExplorer),
                command("Explorador", "Actualizar objetos", "Bases, esquemas y tablas", IconFactory.Kind.REFRESH, this::refreshObjects),
                command("Consulta", "Nueva consulta", "Ctrl+N", IconFactory.Kind.ADD, this::openNewWorkspaceQuery),
                command("Consulta", "Ejecutar consulta", "F5", IconFactory.Kind.PLAY, queryPanel::executeCurrent),
                command("Consulta", "Cancelar consulta", "Esc", IconFactory.Kind.STOP, queryPanel::cancelCurrent),
                command("Consulta", "Dividir editor", "Comparar la consulta activa en paralelo", IconFactory.Kind.DIAGRAM, () -> queryPanel.setEditorSplit(!queryPanel.isEditorSplit())),
                command("Consulta", "Historial SQL", "Consultas recientes", IconFactory.Kind.HISTORY, queryPanel::showHistory),
                command("Consulta", "Reconstruir autocompletado", "Tablas, columnas y palabras reservadas", IconFactory.Kind.REFRESH, () -> { queryPanel.refreshCompletions(); setStatus(tr("Autocompletado actualizado.")); }),
                command("Comparación", "Comparar esquemas", "Generar diferencias SQL", IconFactory.Kind.COMPARE, this::compareSchemas),
                command("Comparación", "Comparar datos", "Revisar diferencias entre tablas", IconFactory.Kind.TABLE, this::compareData),
                command("Herramientas", "Constructor visual de consultas", "Diseñar SELECT y JOIN", IconFactory.Kind.TABLE, () -> openQueryTool("builder")),
                command("Herramientas", "Diseñador de esquemas", "Tablas y relaciones", IconFactory.Kind.SCHEMA, () -> openQueryTool("designer")),
                command("Herramientas", "Buscar datos", "Buscar en varias tablas", IconFactory.Kind.SEARCH, () -> openQueryTool("search")),
                command("Herramientas", "Diseñador de reportes", "Crear, exportar e imprimir", IconFactory.Kind.TABLE, this::openReports),
                command("Herramientas", "Tareas programadas", "Respaldos, reportes y scripts", IconFactory.Kind.EVENT, () -> openTasks(null)),
                command("Herramientas", BackupRehearsalPanel.TITLE, "Respaldo SQL en una base temporal", IconFactory.Kind.BACKUP,
                        () -> addToolTab(tr(BackupRehearsalPanel.TITLE), new BackupRehearsalPanel())),
                command("Herramientas", "Operaciones en segundo plano", "Consultar y cancelar tareas", IconFactory.Kind.HISTORY, this::openOperations),
                command("Herramientas", "Monitor del servidor", "Sesiones, bloqueos y consultas", IconFactory.Kind.DATABASE, this::openServerMonitor),
                command("Herramientas", "Administración específica del motor", "Diagnóstico seguro por motor", IconFactory.Kind.SETTINGS, this::openEngineAdministration),
                command("Herramientas", "Asistente de IA", "Analizar SQL y planes", IconFactory.Kind.SQL, this::openAi),
                command("Git", "Configuración global de Git", "Ubicación, identidad y comportamiento", IconFactory.Kind.SETTINGS, () -> PreferencesDialog.showGit(this)),
                command("Ventana", "Guardar espacio de trabajo", "Pestañas, explorador y distribución", IconFactory.Kind.SAVE, this::saveWorkspaceDialog),
                command("Ventana", "Restaurar espacio de trabajo", "Recuperar una configuración guardada", IconFactory.Kind.REFRESH, this::restoreWorkspaceDialog),
                command("Preferencias", "Idioma y apariencia", "Tema e idioma", IconFactory.Kind.SETTINGS, () -> PreferencesDialog.show(this)),
                command("Ayuda", "Manual de uso", "Guía completa de AdisDB", IconFactory.Kind.INFO, this::openManual),
                command("Ayuda", "Buscar actualizaciones", "Comprobar nueva versión", IconFactory.Kind.UPDATE, () -> checkForUpdates(true))
        );
        CommandPaletteDialog.show(this, commands);
    }
    private CommandPaletteDialog.Command command(String group, String label, String detail, IconFactory.Kind icon, Runnable action) {
        return new CommandPaletteDialog.Command(tr(group), tr(label), tr(detail), icon, action);
    }
    private void saveWorkspaceDialog() {
        if (workspaceLayouts == null) return;
        String initial = AppSettings.get("workspace.last", tr("Predeterminado"));
        String name = JOptionPane.showInputDialog(DialogPosition.owner(this), tr("Nombre del espacio de trabajo:"), initial);
        if (name == null) return;
        try { saveWorkspace(name); setStatus(tr("Espacio de trabajo guardado: ") + name.trim()); }
        catch (Exception error) { showError(tr("Guardar espacio de trabajo"), error); }
    }
    private void saveWorkspace(String name) throws Exception {
        Rectangle bounds = getBounds();
        workspaceLayouts.save(name, new WorkspaceLayoutStore.Layout(explorerVisible, explorerWidth,
                navigator.getSelectedIndex(), bounds.x, bounds.y, bounds.width, bounds.height,
                (getExtendedState() & Frame.MAXIMIZED_BOTH) != 0, queryPanel.isEditorSplit()));
        AppSettings.put("workspace.last", name.trim());
    }
    private void restoreLastWorkspace() {
        if (workspaceLayouts == null) return;
        WorkspaceLayoutStore.Layout layout = workspaceLayouts.load(AppSettings.get("workspace.last", tr("Predeterminado")));
        if (layout != null) applyWorkspace(layout);
    }
    private void restoreWorkspaceDialog() {
        if (workspaceLayouts == null) return;
        List<String> names = workspaceLayouts.names();
        if (names.isEmpty()) { JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Todavía no hay espacios de trabajo guardados.")); return; }
        JComboBox<String> choices = new JComboBox<>(names.toArray(String[]::new));
        if (JOptionPane.showConfirmDialog(DialogPosition.owner(this), choices, tr("Restaurar espacio de trabajo"), JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            WorkspaceLayoutStore.Layout layout = workspaceLayouts.load((String) choices.getSelectedItem());
            if (layout != null) { AppSettings.put("workspace.last", Objects.toString(choices.getSelectedItem(), "")); applyWorkspace(layout); }
        }
    }
    private void applyWorkspace(WorkspaceLayoutStore.Layout layout) {
        int savedWidth = layout.explorerWidth();
        // Older layouts could contain the previous wide explorer. Normalize
        // those saved widths so the application opens compact; users can still
        // enlarge the splitter manually for the current workspace.
        boolean normalized = savedWidth < 300 || savedWidth > 360;
        explorerWidth = normalized ? defaultExplorerWidth() : clampExplorerWidth(savedWidth);
        if (mainSplit != null && layout.explorerVisible() != explorerVisible) toggleExplorer();
        if (mainSplit != null && explorerVisible) mainSplit.setDividerLocation(explorerWidth);
        queryPanel.setEditorSplit(layout.editorSplit());
        if (layout.windowWidth() > 0 && layout.windowHeight() > 0) setSize(layout.windowWidth(), layout.windowHeight());
        boolean savedPosition = ThemeManager.isMac()
                ? layout.windowX() != -1 || layout.windowY() != -1
                : layout.windowX() >= 0 && layout.windowY() >= 0;
        if (savedPosition) setLocation(layout.windowX(), layout.windowY()); else setLocationRelativeTo(null);
        fitMacWindow();
        setExtendedState(layout.maximized() ? Frame.MAXIMIZED_BOTH : Frame.NORMAL);
        if (normalized) SwingUtilities.invokeLater(() -> { if (mainSplit != null && explorerVisible && floatingExplorer == null) { explorerWidth = defaultExplorerWidth(); mainSplit.setDividerLocation(explorerWidth); } });
        if (layout.navigatorTab() >= 0 && layout.navigatorTab() < navigator.getTabCount()) navigator.setSelectedIndex(layout.navigatorTab());
    }
    private void addToolTab(String title,JComponent panel){UiDesign.enhance(panel);workspaceTabs.addTab(title,IconFactory.of(panel instanceof VisualDatabasePanel?IconFactory.Kind.DIAGRAM:panel instanceof DataSearchPanel?IconFactory.Kind.SEARCH:panel instanceof ScheduledTasksPanel?IconFactory.Kind.EVENT:panel instanceof BackgroundOperationsPanel?IconFactory.Kind.HISTORY:IconFactory.Kind.SQL,16),panel);int index=workspaceTabs.indexOfComponent(panel);workspaceTabs.setTabComponentAt(index,closableTab(title,panel));workspaceTabs.setSelectedComponent(panel);}
    private void openOperations(){for(Component component:workspaceTabs.getComponents())if(component instanceof BackgroundOperationsPanel){workspaceTabs.setSelectedComponent(component);return;}addToolTab(tr("Operaciones en segundo plano"),new BackgroundOperationsPanel());}
    private void openServerMonitor(){if(session==null||!session.isOpen()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Conecta una instancia primero."));return;}for(Component component:workspaceTabs.getComponents())if(component instanceof ServerMonitorPanel monitor&&monitor.origin()==session){workspaceTabs.setSelectedComponent(component);return;}addToolTab(tr("Monitor del servidor")+" · "+session.profile().name(),new ServerMonitorPanel(session));}
    private void openEngineAdministration(){
        var current=session;
        if(current==null||!current.isOpen()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Conecta una instancia primero."));return;}
        for(Component component:workspaceTabs.getComponents()){
            if(component instanceof EngineAdministrationPanel panel&&panel.origin()==current){
                workspaceTabs.setSelectedComponent(component);
                return;
            }
        }
        addToolTab(tr("Administración del motor")+" · "+current.profile().name(),
                new EngineAdministrationPanel(current, () -> openQueryStore(current), () -> openPostgresLocks(current)));
    }
    private void openPostgresLocks(JdbcSession origin) {
        for (Component component : workspaceTabs.getComponents()) {
            if (component instanceof PostgresLockMonitorPanel panel && panel.origin() == origin) {
                workspaceTabs.setSelectedComponent(component);
                return;
            }
        }
        addToolTab(tr("Bloqueos de PostgreSQL") + " · " + origin.profile().name(), new PostgresLockMonitorPanel(origin));
    }
    private void openQueryStore(JdbcSession origin){
        for(Component component:workspaceTabs.getComponents()){
            if(component instanceof SqlServerQueryStorePanel panel&&panel.origin()==origin){
                workspaceTabs.setSelectedComponent(component);
                return;
            }
        }
        addToolTab("Query Store · "+origin.profile().name(),new SqlServerQueryStorePanel(origin,history->
                addToolTab(tr("Plan histórico")+" · "+history.database()+" · "+history.planId(),
                        ExecutionPlanPanel.captured(origin,history.statement(),history.parsed())),
                request -> openQueryStoreComparison(origin, request)));
    }
    private void openQueryStoreComparison(JdbcSession origin, QueryStorePlanComparisonPanel.Request request) {
        for (Component component : workspaceTabs.getComponents()) {
            if (component instanceof QueryStorePlanComparisonPanel panel && panel.origin() == origin && panel.request().equals(request)) {
                workspaceTabs.setSelectedComponent(panel);
                return;
            }
        }
        addToolTab(tr("Comparar planes") + " · " + request.queryId(), new QueryStorePlanComparisonPanel(origin, request));
    }
    private void openAudit(){for(Component component:workspaceTabs.getComponents())if(component instanceof AuditPanel){workspaceTabs.setSelectedComponent(component);return;}addToolTab(tr("Auditoría local"),new AuditPanel());}
    private void openDataQuality(){
        if(!requireDatabase())return;if(session.profile().type()==DatabaseType.MONGODB||session.profile().type()==DatabaseType.GENERIC){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Esta herramienta requiere un motor relacional reconocido."));return;}String database=queryPanel.activeDatabase();
        for(Component component:workspaceTabs.getComponents())if(component instanceof DataQualityPanel panel&&panel.origin()==session&&panel.database().equalsIgnoreCase(database)){workspaceTabs.setSelectedComponent(component);return;}
        addToolTab(tr("Calidad de datos")+" · "+database,new DataQualityPanel(session,database));
    }
    private void openDataDictionary(){
        if(!requireDatabase())return;if(session.profile().type()==DatabaseType.MONGODB||session.profile().type()==DatabaseType.GENERIC){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("El diccionario requiere un motor relacional reconocido."));return;}JdbcSession origin=session;String database=queryPanel.activeDatabase();for(Component component:workspaceTabs.getComponents())if(component instanceof DataDictionaryPanel panel&&panel.origin()==origin&&panel.database().equalsIgnoreCase(database)){workspaceTabs.setSelectedComponent(component);return;}addToolTab(tr("Diccionario de datos")+" · "+database,new DataDictionaryPanel(origin,database,item->openTable(origin,item,TableWorkbenchPanel.COLUMNS),()->{activateSession(origin);queryPanel.selectDatabase(database);openQueryTool("designer");}));
    }
    private void openDataLineage(){if(!requireDatabase())return;if(session.profile().type()==DatabaseType.MONGODB||session.profile().type()==DatabaseType.GENERIC){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("El linaje requiere un motor relacional reconocido."));return;}JdbcSession origin=session;String database=queryPanel.activeDatabase();for(Component component:workspaceTabs.getComponents())if(component instanceof DataLineagePanel panel&&panel.origin()==origin&&panel.database().equalsIgnoreCase(database)){workspaceTabs.setSelectedComponent(component);return;}addToolTab(tr("Linaje")+" · "+database,new DataLineagePanel(origin,database));}
    private void openMigrations(){
        // MigrationPanel discovers currently open sessions when the review dialog is opened.
        if(!requireDatabase())return;if(!com.nexodb.db.MigrationService.supported(session.profile().type())){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Las migraciones versionadas requieren un motor SQL relacional reconocido."));return;}JdbcSession origin=session;for(Component component:workspaceTabs.getComponents())if(component instanceof MigrationPanel panel&&panel.origin()==origin){workspaceTabs.setSelectedComponent(component);return;}addToolTab(tr("Migraciones")+" · "+session.profile().name(),new MigrationPanel(origin,sql->{activateSession(origin);queryPanel.showActiveQuery();queryPanel.openNewQuery(sql);}));
    }
    private void openDatabaseDevOps() {
        if (!requireDatabase()) return;
        SqlProjectPanel project = activeSqlProject();
        if (project == null) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),
                    tr("Abre o crea primero un proyecto SQL desde Git > Repositorios locales."),
                    tr("Database DevOps"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JdbcSession origin = session;
        String database = queryPanel.activeDatabase();
        Path root = project.root();
        if (origin.profile().type() == DatabaseType.SQLSERVER) {
            try {
                String catalog = database.isBlank() ? origin.connection().getCatalog() : database;
                withVisualNamespace(origin, catalog, null, selected ->
                        openDatabaseDevOpsTab(origin, selected.database(), selected.schema(), root));
            } catch (SQLException error) {
                showError(tr("Database DevOps"), error);
            }
        } else {
            openDatabaseDevOpsTab(origin, database, null, root);
        }
    }

    private void openDatabaseDevOpsTab(JdbcSession origin, String database, String schema, Path projectRoot) {
        try {
            for (Component component : workspaceTabs.getComponents()) {
                if (component instanceof DatabaseDevOpsPanel panel && panel.origin() == origin
                        && panel.database().equals(database) && Objects.equals(panel.sqlServerSchema(), schema)
                        && panel.projectRoot().equals(projectRoot)) {
                    workspaceTabs.setSelectedComponent(panel);
                    return;
                }
            }
            String descriptor = schema == null ? database : database + "." + schema;
            var tool = new DatabaseDevOpsPanel(origin, database, schema, SqlProjectService.open(projectRoot), sql -> {
                activateSession(origin);
                if (schema == null) queryPanel.openNewQuery(sql);
                else {
                    queryPanel.selectDatabase(database);
                    queryPanel.openScopedQuery(sql, origin, database);
                }
            });
            addToolTab(tr("Database DevOps") + " · " + descriptor, tool);
        } catch (Exception error) {
            showError(tr("Database DevOps"), error);
        }
    }
    private JMenuItem gitActionItem(String text,IconFactory.Kind icon,java.util.function.Consumer<SqlProjectPanel> action){
        JMenuItem item=UiLanguage.text(new JMenuItem(tr(text),IconFactory.of(icon,16)),UiLanguage.key(text));
        item.addActionListener(e->{SqlProjectPanel project=activeSqlProject();if(project==null){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Abre o crea primero un proyecto SQL desde Git > Repositorios locales."),tr("Git"),JOptionPane.INFORMATION_MESSAGE);return;}action.accept(project);});
        return item;
    }
    private SqlProjectPanel activeSqlProject(){
        Component selected=workspaceTabs.getSelectedComponent();if(selected instanceof SqlProjectPanel project)return project;
        List<SqlProjectPanel> projects=new ArrayList<>();for(Component component:workspaceTabs.getComponents())if(component instanceof SqlProjectPanel project)projects.add(project);
        return projects.size()==1?projects.get(0):null;
    }
    private void openLastGitRepository(String raw){try{Path path=Path.of(raw);if(!Files.isDirectory(path)){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("El último repositorio ya no existe."),tr("Git"),JOptionPane.INFORMATION_MESSAGE);return;}openSqlProjectService(SqlProjectService.open(path));}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("Git"),JOptionPane.ERROR_MESSAGE);}}
    private void cloneGitRepository(){
        if(!LicenseGate.ensure(this))return;
        JTextField url=new JTextField("",38),folder=new JTextField(AppSettings.get("git.defaultLocation",""),38);JButton choose=new JButton(tr("Elegir…"));
        JPanel destination=new JPanel(new BorderLayout(6,0));destination.add(folder,BorderLayout.CENTER);destination.add(choose,BorderLayout.EAST);
        choose.addActionListener(e->{JFileChooser chooser=new JFileChooser();chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);chooser.setDialogTitle(tr("Selecciona la carpeta destino del repositorio"));if(chooser.showSaveDialog(DialogPosition.owner(this))==JFileChooser.APPROVE_OPTION)folder.setText(chooser.getSelectedFile().toPath().toString());});
        JPanel form=new JPanel(new GridLayout(0,1,6,6));form.add(new JLabel(tr("URL HTTPS o SSH del repositorio:")));form.add(url);form.add(new JLabel(tr("Carpeta destino:")));form.add(destination);
        if(JOptionPane.showConfirmDialog(DialogPosition.owner(this),form,tr("Clonar repositorio Git"),JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)return;
        if(url.getText().isBlank()||folder.getText().isBlank()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Indica la URL y la carpeta destino."),tr("Git"),JOptionPane.WARNING_MESSAGE);return;}
        try{openSqlProjectService(SqlProjectService.cloneRepository(Path.of(folder.getText().trim()),url.getText().trim()));}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("Git"),JOptionPane.ERROR_MESSAGE);}
    }
    private void createGitRepository(){
        if(!LicenseGate.ensure(this))return;JFileChooser chooser=new JFileChooser(AppSettings.get("git.defaultLocation",""));chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);chooser.setDialogTitle(tr("Selecciona dónde crear el repositorio Git"));if(chooser.showOpenDialog(DialogPosition.owner(this))!=JFileChooser.APPROVE_OPTION)return;
        String name=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nombre del repositorio:"),"proyecto-sql");if(name==null)return;name=name.trim();if(name.isBlank()||name.contains("/")||name.contains("\\")){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Escribe un nombre sin rutas."),tr("Git"),JOptionPane.WARNING_MESSAGE);return;}
        try{Path root=chooser.getSelectedFile().toPath().resolve(name);if(nonEmptyDirectory(root))throw new java.io.IOException(tr("La carpeta ya existe y no está vacía."));SqlProjectService service=SqlProjectService.create(root,name);SqlProjectService.GitResult result=service.initGit();if(!result.ok())throw new java.io.IOException(result.output());openSqlProjectService(service);}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("Git"),JOptionPane.ERROR_MESSAGE);}
    }
    private void saveActiveQueryToGit(){
        SqlProjectPanel project=activeSqlProject();if(project==null){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Abre primero un proyecto SQL desde Git."),tr("Guardar consulta en Git"),JOptionPane.INFORMATION_MESSAGE);return;}
        String sql=queryPanel.currentSql();if(sql.isBlank()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("La consulta activa está vacía."),tr("Guardar consulta en Git"),JOptionPane.INFORMATION_MESSAGE);return;}
        String engine=queryPanel.currentSession()==null?"generico":queryPanel.currentSession().profile().type().name().toLowerCase(Locale.ROOT);String prefix=queryPanel.activeDatabase().isBlank()?engine:engine+"-"+safeProjectName(queryPanel.activeDatabase());String name=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nombre del archivo SQL:"),"consulta-"+prefix+".sql");if(name==null||name.isBlank())return;
        Path relative=Path.of("consultas",engine,safeProjectName(name));if(!relative.toString().toLowerCase(Locale.ROOT).endsWith(".sql"))relative=Path.of(relative.toString()+".sql");
        saveProjectQuery(project,queryPanel.currentProjectQuery(),relative);
    }
    private void saveAllQueriesToGit(){
        SqlProjectPanel project=activeSqlProject();if(project==null){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Abre o crea primero un proyecto SQL desde Git."),tr("Guardar consultas en proyecto"),JOptionPane.INFORMATION_MESSAGE);return;}
        List<QueryPanel.ProjectQuery> queries=queryPanel.projectQueries().stream().filter(item->!item.text().isBlank()).toList();
        if(queries.isEmpty()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("No hay consultas con contenido para guardar."),tr("Guardar consultas en proyecto"),JOptionPane.INFORMATION_MESSAGE);return;}
        if(!Confirmations.ask(this,tr("Guardar todas las consultas en el proyecto"),tr("Se guardarán las pestañas SQL con contenido como archivos del proyecto. Las credenciales, resultados y borradores privados no se copiarán. ¿Continuar?")))return;
        Set<Path> used=new HashSet<>();int saved=0;
        for(int i=0;i<queries.size();i++){QueryPanel.ProjectQuery query=queries.get(i);Path relative=projectRelativePath(project,query,i+1,used);if(saveProjectQuery(project,query,relative))saved++;}
        setStatus(tr("%s consultas guardadas en el proyecto. Revisa Cambios Git antes de crear el commit.",saved));
    }
    private boolean saveProjectQuery(SqlProjectPanel project,QueryPanel.ProjectQuery query,Path relative){
        if(query==null||query.text().isBlank())return false;Path destination=project.root().resolve(relative).normalize();
        try{
            if(Files.exists(destination)&&(!Files.isRegularFile(destination)||!Files.readString(destination).equals(query.text()))){
                int answer=JOptionPane.showConfirmDialog(this,tr("El archivo ya existe y tiene cambios externos:")+"\n"+relative+"\n\n"+tr("¿Reemplazarlo con el contenido de la pestaña?"),tr("Conflicto de archivo Git"),JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE);if(answer!=JOptionPane.YES_OPTION)return false;
            }
            String hash=project.writeProjectFile(relative,query.text());queryPanel.markSaved(query.pane(),destination,query.text(),hash);return true;
        }catch(Exception error){JOptionPane.showMessageDialog(this,error.getMessage(),tr("Guardar consulta en proyecto"),JOptionPane.ERROR_MESSAGE);return false;}
    }
    private Path projectRelativePath(SqlProjectPanel project,QueryPanel.ProjectQuery query,int ordinal,Set<Path> used){
        Path relative=null;try{if(query.path()!=null){Path path=query.path().toAbsolutePath().normalize();Path root=project.root().toAbsolutePath().normalize();if(path.startsWith(root)&&!path.equals(root))relative=root.relativize(path);}}catch(Exception ignored){}
        if(relative==null||relative.toString().isBlank()||!relative.toString().toLowerCase(Locale.ROOT).endsWith(".sql")){String title=safeProjectName(query.title().isBlank()?"consulta-"+ordinal:query.title());if(!title.toLowerCase(Locale.ROOT).endsWith(".sql"))title+=".sql";relative=Path.of("consultas",title);}
        Path candidate=relative;int suffix=2;while(used.contains(candidate)){String file=candidate.getFileName().toString();int dot=file.lastIndexOf('.');String base=dot>0?file.substring(0,dot):file;String ext=dot>0?file.substring(dot):".sql";candidate=candidate.resolveSibling(base+"-"+suffix+++ext);}used.add(candidate);return candidate;
    }
    private void openSqlProject(boolean create){
        if(!LicenseGate.ensure(this))return;JFileChooser chooser=new JFileChooser();chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);chooser.setDialogTitle(tr(create?"Selecciona la carpeta donde crear el proyecto":"Abrir proyecto SQL"));String last=AppSettings.get("sqlProject.lastPath","");if(!last.isBlank()){Path previous=Path.of(last),folder=Files.isDirectory(previous)?previous:previous.getParent();if(folder!=null&&Files.isDirectory(folder))chooser.setCurrentDirectory(folder.toFile());}
        if(chooser.showOpenDialog(DialogPosition.owner(this))!=JFileChooser.APPROVE_OPTION)return;Path selected=chooser.getSelectedFile().toPath();try{SqlProjectService service;if(create){String name=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nombre del proyecto SQL:"),"proyecto-sql");if(name==null)return;name=name.trim();if(name.isBlank()||name.contains("/")||name.contains("\\"))throw new java.io.IOException(tr("Escribe un nombre de proyecto sin rutas."));Path root=selected.resolve(name);if(nonEmptyDirectory(root))throw new java.io.IOException(tr("La carpeta del proyecto ya existe y no está vacía."));service=SqlProjectService.create(root,name);}else service=SqlProjectService.open(selected);openSqlProjectService(service);}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("Proyecto SQL"),JOptionPane.ERROR_MESSAGE);}
    }
    private void openSqlProjectService(SqlProjectService service){for(Component component:workspaceTabs.getComponents())if(component instanceof SqlProjectPanel project&&project.root().equals(service.root())){workspaceTabs.setSelectedComponent(component);updateRepositorySelector();return;}SqlProjectPanel panel=new SqlProjectPanel(service,path->{queryPanel.showActiveQuery();queryPanel.openSqlPath(path);}, () -> session,
            (target, item) -> openTable(target, item, TableWorkbenchPanel.COLUMNS));addToolTab(tr("Proyecto SQL")+" · "+service.name(),panel);AppSettings.put("sqlProject.lastPath",service.root().toString());rememberRepository(service.root());updateRepositorySelector();}
    private static boolean nonEmptyDirectory(Path path)throws java.io.IOException{if(!Files.isDirectory(path))return false;try(var entries=Files.list(path)){return entries.findAny().isPresent();}}
    private void openManual(){for(Component component:workspaceTabs.getComponents())if(component instanceof HelpManualPanel){workspaceTabs.setSelectedComponent(component);return;}addToolTab(tr("Manual de uso"),new HelpManualPanel());}
    private void updateOperationsIndicator(){if(!SwingUtilities.isEventDispatchThread()){SwingUtilities.invokeLater(this::updateOperationsIndicator);return;}int active=BackgroundOperations.activeCount(),queued=BackgroundOperations.queuedCount();operationsButton.setText(Integer.toString(active));UiLanguage.tooltip(operationsButton,UiLanguage.caption(active==0?tr("Sin operaciones en segundo plano"):tr("Operaciones activas: ")+active+(queued>0?tr(" · En espera: ")+queued:"")));}
    private boolean requireDatabase(){if(!LicenseGate.ensure(this))return false;if(session==null||!session.isOpen()||queryPanel.activeDatabase().isBlank()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Conecta y selecciona una base de datos primero."));return false;}return true;}
    private void openQueryTool(String tool){
        if(tool.equals("reports")){openReports();return;}
        if(tool.equals("ai")){openAi();return;}
        if(tool.equals("plan")){openPlan();return;}
        setWorkspaceVisible(true);
        if(!requireDatabase())return;JdbcSession origin=session;String database=queryPanel.activeDatabase();
        if(origin.profile().type()==DatabaseType.MONGODB||origin.profile().type()==DatabaseType.GENERIC){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("El diseñador visual requiere un motor relacional reconocido. El editor SQL sigue disponible para esta conexión."));return;}
        java.util.function.Consumer<String> open=sql->insertTemplate(origin,sql);
        if (tool.equals("search")) {
            openDataSearch(origin, database, null, "");
            return;
        }
        boolean designer = tool.equals("designer");
        withVisualNamespace(origin, database, null, namespace -> addToolTab(
                tr(designer ? "Diseñador de esquemas" : "Constructor visual de consultas") + " · " + namespace.label(),
                new VisualDatabasePanel(origin, namespace.database(), namespace.schema(), designer,
                        namespace.schema() == null ? open : sql -> openVisualQuery(origin, namespace, sql),
                        item -> openTable(origin, item, TableWorkbenchPanel.COLUMNS),
                        () -> { if (session == origin) refreshObjects(); else refreshConnectionObjects(origin); })));
    }

    private record VisualNamespace(String database, String schema, String requiredCatalog) {
        VisualNamespace(String database, String schema) {
            this(database, schema, schema == null ? null : database);
        }
        String label() {
            return schema == null ? database : database + "." + schema;
        }
    }

    private void withVisualNamespace(JdbcSession target, String catalog, String schema, Consumer<VisualNamespace> action) {
        if (target.profile().type() == DatabaseType.POSTGRESQL) {
            runObjectTask("Leyendo esquema de PostgreSQL…",
                    () -> {
                        var connection = target.connection();
                        synchronized (connection) {
                            String resolvedSchema = PostgresSupport.visualSchema(connection, catalog, schema);
                            return new VisualNamespace(resolvedSchema, null, connection.getCatalog());
                        }
                    },
                    namespace -> { if (target.isOpen()) action.accept(namespace); });
        } else if (target.profile().type() == DatabaseType.SQLSERVER && (schema == null || schema.isBlank())) {
            runObjectTask("Leyendo esquemas de SQL Server…", () -> {
                synchronized (target.connection()) {
                    return SchemaObjectLister.listSchemas(target, catalog, null).stream()
                            .filter(item -> item.catalog().equalsIgnoreCase(catalog))
                            .map(SchemaObjectLister.Item::name).distinct().toList();
                }
            }, schemas -> {
                if (!target.isOpen()) return;
                if (schemas.isEmpty()) {
                    showError(tr("Esquema de SQL Server"), new SQLException(tr("No hay esquemas disponibles en esta base de datos.")));
                    return;
                }
                Object initial = schemas.contains("dbo") ? "dbo" : schemas.get(0);
                Object selected = JOptionPane.showInputDialog(DialogPosition.owner(this),
                        tr("Selecciona el esquema de trabajo en %s.", catalog), tr("Esquema de SQL Server"),
                        JOptionPane.PLAIN_MESSAGE, null, schemas.toArray(), initial);
                if (selected instanceof String name) action.accept(new VisualNamespace(catalog, name));
            });
        } else {
            action.accept(new VisualNamespace(catalog, target.profile().type() == DatabaseType.SQLSERVER ? schema : null));
        }
    }

    private void openVisualQuery(JdbcSession target, VisualNamespace namespace, String sql) {
        activateSession(target);
        if (namespace.requiredCatalog() != null) queryPanel.selectDatabase(namespace.requiredCatalog());
        queryPanel.openScopedQuery(sql, target, namespace.requiredCatalog());
    }
    private void openReports(){
        if(!LicenseGate.ensure(this))return;
        var source=queryPanel.currentReportSource();
        var sources=source.snapshots().get();
        var panel=new com.nexodb.reporting.ui.ReportDesignerPanel(source.snapshots(),sources.isEmpty()?null:sources.get(0),
                (data,path,format)->DataExporter.write(new QueryResult(data.columns(),data.rows(),-1,0,data.limited()),path,
                        format==com.nexodb.reporting.ReportExporter.Format.XLSX?DataExporter.Format.XLSX:DataExporter.Format.CSV,"reporte"),this::setStatus,source.refresh());
        addToolTab(tr("Reportería"),panel);
    }
    private void openAi(){
        openAi(queryPanel.analysisSql(),"");
    }
    private void openAi(String input,String plan){
        if(!LicenseGate.ensure(this))return;JdbcSession origin=queryPanel.currentSession()!=null?queryPanel.currentSession():session;
        String database=queryPanel.currentSession()==origin?queryPanel.activeDatabase():origin==null?"":origin.profile().database();
        var panel=new AiAssistantPanel(input,AiSchemaContext.header(origin,database),this::openAiDraft);
        panel.setContextSource(origin,database);
        panel.setContextResolver(()->{JdbcSession selected=queryPanel.currentSession()!=null?queryPanel.currentSession():session;String active=selected==queryPanel.currentSession()?queryPanel.activeDatabase():selected==null?"":selected.profile().database();return new AiAssistantPanel.ContextSelection(selected,active);});
        if(!plan.isBlank())panel.setPlanContext(plan);addToolTab(tr("Asistente de IA"),panel);
    }
    private void openAiDraft(String sql, AiAssistantPanel.ContextSelection scope) {
        if (scope == null || scope.session() == null) {
            queryPanel.openNewQuery(sql);
            return;
        }
        JdbcSession source = scope.session();
        if (!source.isOpen()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),
                    tr("La conexión usada para la propuesta se cerró. Genera otra propuesta con la conexión activa."),
                    tr("Asistente de IA"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        activateSession(source);
        queryPanel.selectDatabase(scope.database());
        String requiredDatabase = scope.database().isBlank() ? null : scope.database();
        queryPanel.openScopedQuery(sql, source, requiredDatabase);
    }
    private void openPlan(){
        if(!LicenseGate.ensure(this))return;if(session==null||!session.isOpen()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Conecta primero una base de datos."));return;}JdbcSession origin=session;
        var panel=new ExecutionPlanPanel(origin,queryPanel.analysisSql(),busy->{queryPanel.setExternalBusy(busy);setBusy(busy);},sql->{if(origin.isOpen())activateSession(origin);queryPanel.openNewQuery(sql);});
        if (origin.effectiveType() == DatabaseType.ORACLE) panel.setOracleSchema(queryPanel.activeDatabase());
        panel.setAiHandler((query,rawPlan)->{if(origin.isOpen())activateSession(origin);openAi(query,rawPlan);});addToolTab(tr("Plan de ejecución"),panel);
    }
    private void openTasks(com.nexodb.db.ScheduledTasks.Kind kind){
        ScheduledTasksPanel panel=null;for(int i=0;i<workspaceTabs.getTabCount();i++)if(workspaceTabs.getComponentAt(i) instanceof ScheduledTasksPanel found){panel=found;break;}
        if(panel==null){panel=new ScheduledTasksPanel(scheduledTasks,profileStore::load,session==null?"":session.profile().id(),queryPanel.activeDatabase(),sessions::get);addToolTab(tr("Tareas programadas"),panel);}else workspaceTabs.setSelectedComponent(panel);
        if(kind!=null)panel.create(kind);
    }
    private void importExternal(){
        if(!requireDatabase())return;Object[] options={tr("Archivo CSV / TSV"),tr("Otra tabla o conexión")};int choice=JOptionPane.showOptionDialog(DialogPosition.owner(this),tr("Origen de los datos:"),tr("Importar datos externos"),JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,options,options[0]);
        if(choice==1){chooseTableToCopy(session,new SchemaItem(SchemaItem.Kind.SCHEMA,queryPanel.activeDatabase(),null,queryPanel.activeDatabase(),""));return;}if(choice!=0)return;ConnectionProfile profile=session.profile();if(profile.readOnly()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("La conexión es de solo lectura."));return;}
        if(profile.type()!=DatabaseType.MYSQL&&profile.type()!=DatabaseType.MARIADB){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("La importación CSV de esta versión está disponible para MySQL y MariaDB."));return;}
        char[] password=null;try{if(secretStore.has(profile.id()))password=secretStore.load(profile.id());else{JPasswordField field=new JPasswordField(24);if(JOptionPane.showConfirmDialog(DialogPosition.owner(this),new Object[]{tr("Contraseña para abrir una conexión independiente:"),field},tr("Importar datos"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;password=field.getPassword();}new CsvImportDialog(this,profile,password,queryPanel.activeDatabase()).setVisible(true);refreshConnectionObjects(session);}catch(Exception error){showError(tr("Importar datos"),error);}finally{if(password!=null)Arrays.fill(password,'\0');}
    }

    private void showAbout() {
        JTextPane details = new JTextPane();
        details.setContentType("text/html");
        details.setText("<html><body style='font-family:Segoe UI;font-size:11px'>"
                + "<b style='font-size:15px'>AdisDB " + UpdateService.CURRENT_VERSION + "</b><br>"
                + "<span style='color:#0FB8C8'>Suite AdisOne · www.adisone.com</span><br><br>"
                + tr("Cliente universal de bases de datos mediante JDBC.<br><br>")
                + tr("<b>Creador:</b> Alex Mite Salazar<br>")
                + tr("<b>Correo:</b> alexo8ec@hotmail.com<br><br>")
                + tr("MySQL y MariaDB incluyen sus controladores oficiales.<br>Las contraseñas no se guardan.")
                + "</body></html>");
        details.setEditable(false);
        details.setOpaque(false);
        details.setBorder(new EmptyBorder(8, 8, 8, 8));
        JOptionPane.showMessageDialog(DialogPosition.owner(this), details, tr("Acerca de AdisDB"), JOptionPane.INFORMATION_MESSAGE);
    }

    private void styleToolbarButton(AbstractButton button, IconFactory.Kind icon, String tooltip) {
        button.setIcon(IconFactory.of(icon));
        UiLanguage.tooltip(button, UiLanguage.caption(tooltip));
        button.setIconTextGap(7);
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setMargin(new Insets(6, 10, 6, 10));
    }

    private void scheduleAutomaticUpdateCheck() {
        if (updateService.getManifestUrl().isBlank()) return;
        javax.swing.Timer timer = new javax.swing.Timer(5000, e -> checkForUpdates(false));
        timer.setRepeats(false);
        timer.start();
    }

    private void configureUpdateChannel() {
        JTextField url = new JTextField(updateService.getManifestUrl(), 48);
        url.putClientProperty("JTextField.placeholderText", "https://servidor.example/nexodb/update-manifest.json");
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        JLabel explanation = new JLabel(tr("<html><b>Las actualizaciones normales no requieren configurar nada.</b><br>")
                + tr("Esta opción es para quien publica AdisDB en un servidor propio. Debe apuntar directamente<br>")
                + tr("al archivo <code>update-manifest.json</code> mediante HTTPS.</html>"));
        explanation.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel fieldLabel = UiLanguage.text(new JLabel(tr("Dirección del manifiesto:")), UiLanguage.key("Dirección del manifiesto:"));
        fieldLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        url.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel verification = UiLanguage.text(new JLabel(tr("<html>AdisDB comprobará la versión y la firma SHA-256 antes de instalar.</html>")), UiLanguage.key("<html>AdisDB comprobará la versión y la firma SHA-256 antes de instalar.</html>"));
        verification.setForeground(UIManager.getColor("Label.disabledForeground"));
        verification.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(explanation);
        panel.add(Box.createVerticalStrut(12));
        panel.add(fieldLabel);
        panel.add(Box.createVerticalStrut(5));
        panel.add(url);
        panel.add(Box.createVerticalStrut(7));
        panel.add(verification);
        int answer = JOptionPane.showConfirmDialog(DialogPosition.owner(this), panel, tr("Canal de actualizaciones"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) return;
        try {
            updateService.setManifestUrl(url.getText());
            if (url.getText().isBlank()) {
                setStatus(new Object[]{UiLanguage.key("Canal predeterminado de actualizaciones restaurado")});
            } else {
                setStatus(new Object[]{UiLanguage.key("Canal de actualizaciones guardado")});
                checkForUpdates(true);
            }
        } catch (Exception error) {
            showError(tr("Canal no válido"), rootCause(error));
        }
    }

    private void checkForUpdates(boolean manual) {
        if (manual && !LicenseGate.ensure(this)) {
            setStatus(tr("La búsqueda de actualizaciones requiere una licencia activa."));
            return;
        }
        if (!manual && !LicenseGate.licensed()) return;
        if (checkingUpdates) {
            if (manual) setStatus(tr("Ya se está buscando una actualización…"));
            return;
        }
        if (updateService.getManifestUrl().isBlank()) {
            if (manual) {
                setStatus(tr("No hay un canal de actualizaciones configurado."));
                JOptionPane.showMessageDialog(DialogPosition.owner(this),
                    "Esta copia todavía no tiene un canal público de actualizaciones.\n\n"
                            + "El administrador debe publicar update-manifest.json y el ZIP en un servidor HTTPS, "
                            + "y generar AdisDB con esa dirección. La configuración manual está en Ayuda → "
                            + "Canal de actualizaciones (administrador).",
                    tr("Canal aún no publicado"), JOptionPane.INFORMATION_MESSAGE);
            }
            return;
        }
        checkingUpdates = true;
        if (manual) setStatus(tr("Buscando actualizaciones…"));
        new SwingWorker<UpdateService.UpdateInfo, Void>() {
            @Override protected UpdateService.UpdateInfo doInBackground() throws Exception { return updateService.check(); }

            @Override protected void done() {
                try {
                    UpdateService.UpdateInfo update = get();
                    if (UpdateService.isNewer(update.version(), UpdateService.CURRENT_VERSION)) {
                        offerUpdate(update);
                        if (manual) setStatus(tr("Actualización disponible: ") + update.version());
                        if (manual) SwingUtilities.invokeLater(MainFrame.this::showNotifications);
                    } else {
                        if (manual) setStatus(tr("AdisDB está actualizado · versión ") + UpdateService.CURRENT_VERSION);
                    }
                } catch (Exception error) {
                    if (manual) {
                        setStatus(tr("No se pudo buscar actualizaciones."));
                        JOptionPane.showMessageDialog(DialogPosition.owner(MainFrame.this),
                                UpdateService.explainError(error), tr("No se pudo buscar actualizaciones"), JOptionPane.WARNING_MESSAGE);
                    }
                } finally {
                    checkingUpdates = false;
                }
            }
        }.execute();
    }

    private void offerUpdate(UpdateService.UpdateInfo update) {
        if (update == null) return;
        // Automatic checks no longer interrupt the user with a modal dialog.
        // The update is kept in the notification center so it can be reviewed
        // and installed from the lower-right bell when convenient.
        pendingUpdateNotification = update;
        updateNotificationBadge();
    }

    private void downloadAndInstall(UpdateService.UpdateInfo update) {
        if(!LicenseGate.ensure(this))return;
        JDialog progressDialog = new CenteredDialog(this, tr("Descargando actualización en segundo plano"), true);
        JProgressBar progress = new JProgressBar(0, 100);
        progress.setStringPainted(true);
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(new EmptyBorder(18, 18, 18, 18));
        panel.add(new JLabel(tr("Descargando y verificando AdisDB ") + update.version() + tr(" mientras la aplicación permanece abierta…")), BorderLayout.NORTH);
        panel.add(progress, BorderLayout.CENTER);
        progressDialog.setContentPane(panel);
        progressDialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        progressDialog.pack();
        progressDialog.setSize(Math.max(470, progressDialog.getWidth()), progressDialog.getHeight());

        SwingWorker<Path, Void> download = new SwingWorker<>() {
            @Override protected Path doInBackground() throws Exception {
                return updateService.download(update, value -> SwingUtilities.invokeLater(() -> progress.setValue(value)));
            }

            @Override protected void done() {
                progressDialog.dispose();
                Path packageFile = null;
                boolean handedOff = false;
                try {
                    packageFile = get();
                    if(!LicenseGate.ensure(MainFrame.this))return;
                    int install = JOptionPane.showConfirmDialog(DialogPosition.owner(MainFrame.this),
                            UpdateService.canInstallInPlace()
                                    ? tr("La actualización fue descargada y verificada mientras AdisDB estaba abierto.\n\n¿Aplicarla ahora? AdisDB se cerrará, se actualizará y volverá a abrir automáticamente.")
                                    : tr("La actualización fue descargada y verificada.\n\n¿Abrir el paquete con el instalador de tu sistema?"),
                            tr("Instalar actualización"), JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
                    if (install == JOptionPane.YES_OPTION) {
                        if(!canCloseStoredWorkspaces()||!queryPanel.confirmDiscardResults()||!queryPanel.saveDraftBeforeClose())return;
                        updateService.launchInstaller(packageFile, update.version());
                        handedOff = true;
                        if (UpdateService.canInstallInPlace()) {
                            closeAllSessions();
                            dispose();
                            System.exit(0);
                        }
                    }
                } catch (Exception error) {
                    JOptionPane.showMessageDialog(DialogPosition.owner(MainFrame.this), UpdateService.explainError(error),
                            tr("No se pudo instalar la actualización"), JOptionPane.WARNING_MESSAGE);
                } finally {
                    if (packageFile != null && !handedOff) {
                        try { Files.deleteIfExists(packageFile); }
                        catch (IOException ignored) { packageFile.toFile().deleteOnExit(); }
                    }
                }
            }
        };
        download.execute();
        progressDialog.setVisible(true);
    }

    private void configureProfiles() {
        JPopupMenu profileMenu = new JPopupMenu();
        JMenuItem connectItem = UiLanguage.text(new JMenuItem(tr("Conectar"), IconFactory.of(IconFactory.Kind.CONNECT, 16)), UiLanguage.key("Conectar"));
        JMenuItem editItem = UiLanguage.text(new JMenuItem(tr("Modificar"), IconFactory.of(IconFactory.Kind.EDIT, 16)), UiLanguage.key("Modificar"));
        JMenuItem deleteItem = UiLanguage.text(new JMenuItem(tr("Eliminar"), IconFactory.of(IconFactory.Kind.DELETE, 16)), UiLanguage.key("Eliminar"));
        connectItem.addActionListener(e -> connectSelected());
        editItem.addActionListener(e -> editSelected());
        deleteItem.addActionListener(e -> deleteSelected());
        profileMenu.add(connectItem);
        profileMenu.add(editItem);
        profileMenu.addSeparator();
        profileMenu.add(deleteItem);

        profileList.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && profileList.getSelectedValue() != null) connectSelected();
            }
            @Override public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) showProfileMenu(e);
            }
            @Override public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) showProfileMenu(e);
            }
        });
        profileList.addListSelectionListener(e -> updateConnectionActions());
    }

    private void showProfileMenu(MouseEvent e) {
        if (profileList.getSelectedValue() == null) return;
        int index = profileList.locationToIndex(e.getPoint());
        if (index >= 0) profileList.setSelectedIndex(index);
        JPopupMenu menu = new JPopupMenu();
        JMenuItem connectItem = UiLanguage.text(new JMenuItem(tr("Conectar"), IconFactory.of(IconFactory.Kind.CONNECT, 16)), UiLanguage.key("Conectar"));
        JMenuItem editItem = UiLanguage.text(new JMenuItem(tr("Modificar"), IconFactory.of(IconFactory.Kind.EDIT, 16)), UiLanguage.key("Modificar"));
        JMenuItem deleteItem = UiLanguage.text(new JMenuItem(tr("Eliminar"), IconFactory.of(IconFactory.Kind.DELETE, 16)), UiLanguage.key("Eliminar"));
        connectItem.addActionListener(e2 -> connectSelected());
        editItem.addActionListener(e2 -> editSelected());
        deleteItem.addActionListener(e2 -> deleteSelected());
        menu.add(connectItem);
        menu.add(editItem);
        menu.addSeparator();
        menu.add(deleteItem);
        menu.show(profileList, e.getX(), e.getY());
    }

    private void configureTree() {
        // The root is only an internal model container.  Showing it exposed a
        // redundant "Conexiones activas (n)" row above the engine groups.  The
        // explorer now starts directly with MySQL (n), SQL Server (n), SQLite
        // (n), etc., while keeping the same expandable hierarchy underneath.
        objectTree.setRootVisible(false);
        objectTree.setShowsRootHandles(false);
        objectTree.setLargeModel(true);
        objectTree.setRowHeight(25);
        objectTree.putClientProperty("Tree.wideSelection", true);
        objectTree.putClientProperty("Tree.selectionArc", 8);
        objectTree.setCellRenderer(new ObjectTreeRenderer());
        bindObjectKey(KeyEvent.VK_F4,"object-create",()->selectedExplorerAction("create"));
        bindObjectKey(KeyEvent.VK_F6,"object-edit",()->selectedExplorerAction("edit"));
        bindObjectKey(KeyEvent.VK_DELETE,"object-drop",()->selectedExplorerAction("drop"));
        bindObjectKey(KeyEvent.VK_F2,"object-rename",()->selectedExplorerAction("rename"));
        bindObjectKey(KeyEvent.VK_F7,"object-indexes",()->selectedExplorerAction("indexes"));
        bindObjectKey(KeyEvent.VK_F10,"object-relations",()->selectedExplorerAction("relations"));
        bindObjectKey(KeyEvent.VK_F11,"object-open",()->selectedExplorerAction("open"));
        bindObjectKey(KeyEvent.VK_F11, KeyEvent.CTRL_DOWN_MASK, "object-open-new",()->selectedExplorerAction("open-new"));
        bindObjectKey(KeyEvent.VK_DELETE, KeyEvent.SHIFT_DOWN_MASK, "object-truncate",()->selectedExplorerAction("truncate"));
        objectTree.addTreeWillExpandListener(new TreeWillExpandListener() {
            @Override public void treeWillExpand(TreeExpansionEvent event) throws ExpandVetoException {
                Object node = event.getPath().getLastPathComponent();
                if (node instanceof LazyNode lazy){
                    selectObjectDatabase(lazy.nodeSession(),lazy.item());
                    loadNode(lazy);
                }
            }
            @Override public void treeWillCollapse(TreeExpansionEvent event) {}
        });
        objectTree.addTreeSelectionListener(event -> {
            Object selected = objectTree.getLastSelectedPathComponent();
            if (selected instanceof LazyNode node) selectObjectDatabase(node.nodeSession(), node.item());
            updateConnectionActions();
        });
        objectTree.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { showTreeMenuIfNeeded(e); }
            @Override public void mouseReleased(MouseEvent e) { showTreeMenuIfNeeded(e); }
            @Override public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                TreePath path = objectTree.getPathForLocation(e.getX(), e.getY());
                if (path == null) return;
                LazyNode node = (LazyNode) path.getLastPathComponent();
                SchemaItem item = node.item();
                JdbcSession target = node.nodeSession();
                if (e.getClickCount() == 1 && item.kind() == SchemaItem.Kind.SCHEMA && target != null
                        && target.profile().type() == DatabaseType.POSTGRESQL) {
                    activateDatabase(target, item);
                    return;
                }
                if (e.getClickCount() != 2) return;
                String interruptedId = interruptedNodeId(node);
                if (interruptedId != null) retryConnection(interruptedId);
                else if (item.kind() == SchemaItem.Kind.ROOT && target != null) activateSession(target);
                else if (item.kind() == SchemaItem.Kind.SCHEMA
                        && target != null && target.profile().type() == DatabaseType.POSTGRESQL) activateDatabase(target, item);
                else if (item.kind() == SchemaItem.Kind.TABLE || item.kind() == SchemaItem.Kind.VIEW) openTable(target, item, item.kind()==SchemaItem.Kind.TABLE?TableWorkbenchPanel.COLUMNS:TableWorkbenchPanel.DATA);
                else if (isProgrammableObject(item.kind())) openDefinition(target, item);
            }
        });
    }

    private void loadProfiles() {
        profileModel.clear();
        for (ConnectionProfile profile : profileStore.load()) profileModel.addElement(profile);
        if (!profileModel.isEmpty()) profileList.setSelectedIndex(0);
    }

    private void loadProfilesAsync(boolean offerGettingStarted) {
        setStatus(new Object[]{UiLanguage.key("Cargando perfiles…")});
        setBusy(true);
        new SwingWorker<List<ConnectionProfile>, Void>() {
            @Override protected List<ConnectionProfile> doInBackground() { return profileStore.load(); }

            @Override protected void done() {
                profileModel.clear();
                try {
                    for (ConnectionProfile profile : get()) profileModel.addElement(profile);
                    if (!profileModel.isEmpty()) profileList.setSelectedIndex(0);
                    setStatus(new Object[]{UiLanguage.key("Listo")});
                    if (offerGettingStarted && profileModel.isEmpty() && workspaceTabs.getTabCount() <= 1
                            && queryPanel.currentSql().isBlank() && !Boolean.parseBoolean(AppSettings.get("onboarding.shown", "false"))) {
                        openGettingStarted();
                        AppSettings.put("onboarding.shown", "true");
                    }
                } catch (Exception ex) {
                    setStatus(new Object[]{UiLanguage.key("No se pudieron cargar los perfiles; puedes crear uno nuevo.")});
                }
                updateConnectionActions();
                setBusy(false);
            }
        }.execute();
    }

    private void newConnection() {
        ConnectionDialog.Result answer = new ConnectionDialog(this, null, secretStore).showDialog();
        if (answer != null) saveConnectionForm(null, answer);
    }

    private void openGettingStarted() {
        setWorkspaceVisible(true);
        if (gettingStarted != null && workspaceTabs.indexOfComponent(gettingStarted) >= 0) {
            workspaceTabs.setSelectedComponent(gettingStarted);
            return;
        }
        gettingStarted = new JPanel(new GridBagLayout());
        var actions = firstStepsPanel("Primeros pasos");
        addFirstStep(actions, "Probar con una base de ejemplo", () -> FirstStepsDemo.show(this));
        addFirstStep(actions, "Conectar MySQL…", () -> startConnection(DatabaseType.MYSQL));
        addFirstStep(actions, "Conectar PostgreSQL…", () -> startConnection(DatabaseType.POSTGRESQL));
        addFirstStep(actions, "Importar perfiles…", this::importConnectionProfiles);
        gettingStarted.add(actions);
        addToolTab(tr("Primeros pasos"), gettingStarted);
    }

    private static JPanel firstStepsPanel(String title) {
        var panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        var heading = new JLabel(tr(title));
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, 18f));
        heading.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(heading);
        panel.add(Box.createVerticalStrut(10));
        return panel;
    }

    private static void addFirstStep(JPanel panel, String label, Runnable action) {
        var button = UiLanguage.button(label);
        button.setAlignmentX(Component.LEFT_ALIGNMENT);
        button.addActionListener(event -> action.run());
        panel.add(button);
        panel.add(Box.createVerticalStrut(6));
    }

    private void startConnection(DatabaseType engine) {
        var form = new ConnectionDialog(this, null, secretStore);
        form.selectEngine(engine);
        var result = form.showDialog();
        if (result != null) saveConnectionForm(null, result, true);
    }

    private void showConnectedSteps(JdbcSession origin) {
        setWorkspaceVisible(true);
        var actions = firstStepsPanel("Usa tu conexión");
        addFirstStep(actions, "Ejecutar una consulta de ejemplo", () -> {
            if (!origin.isOpen()) { setStatus(tr("La conexión está cerrada.")); return; }
            activateSession(origin);
            setWorkspaceVisible(true);
            if (queryPanel.openNewQuery("SELECT 1 AS adisdb;")) queryPanel.executeCurrent();
        });
        addFirstStep(actions, "Comparar dos tablas…", () -> {
            if (!origin.isOpen()) { setStatus(tr("La conexión está cerrada.")); return; }
            var available = sessions.values().stream().filter(JdbcSession::isOpen)
                    .filter(JdbcSession::supportsReadOnlySibling).toList();
            if (available.contains(origin)) new MappedComparisonDialog(this, origin, available).setVisible(true);
        });
        addToolTab(tr("Usa tu conexión"), actions);
    }

    private void importConnectionProfiles() {
        var chooser = new JFileChooser();
        chooser.setDialogTitle(tr("Elige un JSON de pgAdmin o data-sources.json de DBeaver"));
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("JSON (*.json)", "json"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path source = chooser.getSelectedFile().toPath();
        new SwingWorker<com.nexodb.util.ConnectionProfileImport.Preview, Void>() {
            @Override protected com.nexodb.util.ConnectionProfileImport.Preview doInBackground() throws Exception {
                return com.nexodb.util.ConnectionProfileImport.read(source);
            }
            @Override protected void done() {
                if (!isDisplayable()) return;
                try { confirmImportedProfiles(get()); }
                catch (Exception error) { showError(tr("Importar perfiles"), rootCause(error)); }
            }
        }.execute();
    }

    private void confirmImportedProfiles(com.nexodb.util.ConnectionProfileImport.Preview preview) {
        var existing = java.util.Collections.list(profileModel.elements());
        var known = new java.util.HashSet<List<Object>>();
        for (var profile : existing) known.add(connectionKey(profile));
        var pending = preview.profiles().stream().filter(profile -> known.add(connectionKey(profile))).toList();
        var list = new JList<>(pending.toArray(ConnectionProfile[]::new));
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> items, Object value, int index,
                    boolean selected, boolean focus) {
                putClientProperty("html.disable", true);
                super.getListCellRendererComponent(items, value, index, selected, focus);
                if (value instanceof ConnectionProfile p) setText(p.name() + " · " + p.type().displayName()
                        + " · " + p.host() + ":" + p.port() + " · " + p.database());
                return this;
            }
        });
        list.setVisibleRowCount(Math.min(10, Math.max(1, pending.size())));
        int omitted = preview.skipped() + preview.profiles().size() - pending.size();
        if (pending.isEmpty()) {
            JOptionPane.showMessageDialog(this, tr("No hay perfiles compatibles nuevos. Omitidos: %s.", omitted));
            return;
        }
        list.setSelectionInterval(0, pending.size() - 1);
        var description = new JTextArea(tr("Selecciona los perfiles que quieras agregar. Se guardan en solo lectura. Revisa usuario y TLS en Editar antes de conectar.")
                + "\n" + tr("Omitidos por duplicado o configuración incompatible: %s.", omitted), 3, 59);
        description.setEditable(false); description.setOpaque(false);
        description.setLineWrap(true); description.setWrapStyleWord(true);
        int choice = JOptionPane.showConfirmDialog(this, new Object[]{description, new JScrollPane(list)}, tr("Importar perfiles"),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (choice != JOptionPane.OK_OPTION || list.isSelectionEmpty()) return;
        String last = "";
        for (var profile : list.getSelectedValuesList()) {
            last = profileStore.save(profile).id();
            guidedConnections.add(last);
        }
        loadProfiles();
        selectProfile(last);
        setStatus(tr("Perfiles agregados: %s.", list.getSelectedIndices().length));
    }

    private static List<Object> connectionKey(ConnectionProfile profile) {
        return List.of(profile.type(), profile.host().toLowerCase(java.util.Locale.ROOT), profile.port(),
                profile.database(), profile.username(), profile.ssh().enabled());
    }

    private void editSelected() {
        ConnectionProfile selected = profileList.getSelectedValue();
        if (selected == null || connectingProfiles.contains(selected.id()) || !readingConnectionCredentials.add(selected.id())) return;
        setBusy(true);
        updateConnectionActions();
        new SwingWorker<List<SecretStore.Presence>, Void>() {
            @Override protected List<SecretStore.Presence> doInBackground() {
                return List.of(usesDatabasePassword(selected) ? secretStore.presence(selected.id()) : SecretStore.Presence.MISSING,
                        selected.ssh().enabled() ? secretStore.presence(SshConfig.secretId(selected.id())) : SecretStore.Presence.MISSING);
            }

            @Override protected void done() {
                setBusy(false);
                boolean handedOff = false;
                try {
                    if (!isDisplayable() || !profileModel.contains(selected)) return;
                    var presence = get();
                    ConnectionDialog.Result answer = new ConnectionDialog(MainFrame.this, selected, secretStore,
                            presence.get(0), presence.get(1)).showDialog();
                    if (answer != null) {
                        saveConnectionForm(selected, answer);
                        handedOff = true;
                    }
                } catch (Exception error) {
                    showError(tr("No se pudieron recuperar las credenciales"), rootCause(error));
                } finally {
                    if (!handedOff) readingConnectionCredentials.remove(selected.id());
                    updateConnectionActions();
                }
            }
        }.execute();
    }

    private void saveConnectionForm(ConnectionProfile previous, ConnectionDialog.Result answer) {
        saveConnectionForm(previous, answer, false);
    }

    private void saveConnectionForm(ConnectionProfile previous, ConnectionDialog.Result answer, boolean guide) {
        ConnectionProfile saved = profileStore.save(answer.profile());
        if (guide) guidedConnections.add(saved.id());
        readingConnectionCredentials.add(saved.id());
        loadProfiles();
        selectProfile(saved.id());
        JdbcSession current = sessions.get(saved.id());
        boolean reuse = answer.connect() && saved.equals(previous) && current != null && current.isOpen()
                && answer.password().length == 0 && answer.sshSecret().length == 0;
        setBusy(true);
        new SwingWorker<SavedConnectionCredentials, Void>() {
            @Override protected SavedConnectionCredentials doInBackground() throws Exception {
                boolean open = answer.connect() && !reuse;
                char[] database = null, ssh = null;
                try {
                    database = formCredential(saved.id(), answer.password(), answer.rememberPassword(),
                            answer.forgetPassword(), previous != null, open, secretStore);
                    ssh = formCredential(SshConfig.secretId(saved.id()), answer.sshSecret(),
                            answer.rememberSshSecret(), answer.forgetSshSecret(), previous != null, open, secretStore);
                    return new SavedConnectionCredentials(database, ssh, false);
                } catch (Exception error) {
                    clearCredential(database);
                    clearCredential(ssh);
                    throw error;
                } finally {
                    clearCredential(answer.password());
                    clearCredential(answer.sshSecret());
                }
            }

            @Override protected void done() {
                readingConnectionCredentials.remove(saved.id());
                setBusy(false);
                updateConnectionActions();
                SavedConnectionCredentials credentials;
                try { credentials = get(); }
                catch (Exception error) {
                    showError(tr("No se pudo guardar la contraseña en el almacén seguro"), rootCause(error));
                    return;
                }
                if (!isDisplayable() || !profileModel.contains(saved)) {
                    clearCredential(credentials.database());
                    clearCredential(credentials.ssh());
                    return;
                }
                if (reuse) {
                    connectProfile(saved);
                } else if (answer.connect()) {
                    connectWithCredentials(saved, credentials, false, answer.rememberPassword(), answer.rememberSshSecret());
                }
            }
        }.execute();
    }

    static char[] formCredential(String id, char[] entered, boolean remember, boolean forget, boolean existingProfile,
                                 boolean connect, SecretStore store) throws Exception {
        if (!remember) {
            if (forget) store.delete(id);
            return connect ? entered.clone() : null;
        }
        if (!connect) {
            // A blank edit preserves an existing entry, including one that is temporarily unreadable.
            if (entered.length > 0 || !existingProfile) store.save(id, entered);
            return null;
        }
        if (entered.length > 0 || !existingProfile) return entered.clone();
        try {
            return store.load(id);
        } catch (IOException | IllegalArgumentException | SecurityException error) {
            return null; // Prompt before opening JDBC if the requested stored credential is unavailable.
        }
    }

    private void deleteSelected() {
        ConnectionProfile selected = profileList.getSelectedValue();
        if (selected == null) return;
        if (sessions.containsKey(selected.id())) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Desconecta este perfil antes de eliminarlo."), tr("Conexión activa"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        int answer = JOptionPane.showConfirmDialog(DialogPosition.owner(this), tr("¿Eliminar el perfil “") + selected.name() + "”?", tr("Eliminar perfil"), JOptionPane.YES_NO_OPTION);
        if (answer == JOptionPane.YES_OPTION) {
            profileStore.delete(selected);
            removeInterruptedNode(selected.id());
            secretStore.delete(selected.id());
            secretStore.delete(SshConfig.secretId(selected.id()));
            loadProfiles();
        }
    }

    private void selectProfile(String id) {
        for (int i = 0; i < profileModel.size(); i++) {
            if (profileModel.get(i).id().equals(id)) {
                profileList.setSelectedIndex(i);
                break;
            }
        }
    }

    private void connectSelected() {
        ConnectionProfile profile = profileList.getSelectedValue();
        if (profile == null) {
            newConnection();
            return;
        }
        connectProfile(profile);
    }

    private void connectProfile(ConnectionProfile profile) {
        JdbcSession open = sessions.get(profile.id());
        if (open != null && open.isOpen()) {
            activateSession(open);
            showObjectsAfterConnection();
            setStatus(new Object[]{UiLanguage.key("Conexión activa: "), profile.name()});
            return;
        }
        if (connectingProfiles.contains(profile.id()) || !readingConnectionCredentials.add(profile.id())) return;
        InterruptedConnection interrupted = interruptedConnections.get(profile.id());
        if (interrupted != null) setStatus(new Object[]{UiLanguage.key("Reconectando a "), profile.name(), "…"});
        updateConnectionActions();
        setBusy(true);
        new SwingWorker<SavedConnectionCredentials, Void>() {
            @Override protected SavedConnectionCredentials doInBackground() throws Exception {
                if (interrupted != null) interrupted.closed().get();
                return readConnectionCredentials(profile, secretStore::load);
            }

            @Override protected void done() {
                readingConnectionCredentials.remove(profile.id());
                setBusy(false);
                updateConnectionActions();
                try {
                    SavedConnectionCredentials saved = get();
                    if (!isDisplayable() || !java.util.Collections.list(profileModel.elements()).contains(profile)) {
                        clearCredential(saved.database());
                        clearCredential(saved.ssh());
                        return;
                    }
                    ConnectionProfile next = profile;
                    if (interrupted != null && profile.type() == DatabaseType.POSTGRESQL && !interrupted.database().isBlank())
                        next = PostgresSupport.withDatabase(profile, interrupted.database());
                    connectWithCredentials(next, saved);
                } catch (Exception error) {
                    showError(tr("No se pudieron recuperar las credenciales"), rootCause(error));
                }
            }
        }.execute();
    }

    @FunctionalInterface
    interface CredentialLookup { char[] load(String id) throws IOException, InterruptedException; }

    record SavedConnectionCredentials(char[] database, char[] ssh, boolean unreadable) {}

    private static boolean usesDatabasePassword(ConnectionProfile profile) {
        return profile.type() != DatabaseType.SQLITE && profile.authenticationMode() != AuthenticationMode.WINDOWS;
    }

    static SavedConnectionCredentials readConnectionCredentials(ConnectionProfile profile, CredentialLookup lookup)
            throws InterruptedException {
        char[] database = new char[0], ssh = new char[0];
        boolean unreadable = false;
        try {
            if (usesDatabasePassword(profile)) {
                try { database = lookup.load(profile.id()); }
                catch (IOException | IllegalArgumentException | SecurityException error) { database = null; unreadable = true; }
            }
            if (profile.ssh().enabled()) {
                try { ssh = lookup.load(SshConfig.secretId(profile.id())); }
                catch (IOException | IllegalArgumentException | SecurityException error) { ssh = null; unreadable = true; }
            }
            return new SavedConnectionCredentials(database, ssh, unreadable);
        } catch (InterruptedException interrupted) {
            clearCredential(database);
            clearCredential(ssh);
            Thread.currentThread().interrupt();
            throw interrupted;
        }
    }

    private static void clearCredential(char[] secret) {
        if (secret != null) Arrays.fill(secret, '\0');
    }

    private void connectWithCredentials(ConnectionProfile profile, SavedConnectionCredentials saved) {
        connectWithCredentials(profile, saved, false, false, false);
    }

    private void connectWithCredentials(ConnectionProfile profile, SavedConnectionCredentials saved,
                                        boolean rejectedEmptyPassword, boolean keepDatabasePreference, boolean keepSshPreference) {
        char[] databaseSecret = saved.database(), sshSecret = saved.ssh();
        boolean needDatabase = databaseSecret == null, needSsh = sshSecret == null;
        if (!needDatabase && !needSsh) {
            connect(profile, databaseSecret, sshSecret, keepDatabasePreference, keepSshPreference);
            return;
        }
        JPanel panel=new JPanel(new GridBagLayout());GridBagConstraints g=new GridBagConstraints();g.insets=new Insets(4,4,4,4);g.fill=GridBagConstraints.HORIZONTAL;g.gridx=0;g.gridy=0;g.weightx=0;
        JPasswordField databasePassword=new JPasswordField(24),sshPassword=new JPasswordField(24);JCheckBox rememberDatabase=new JCheckBox(tr("Recordar contraseña de base de datos"),SecretStore.isSupported()),rememberSsh=new JCheckBox("Recordar contraseña/frase SSH",SecretStore.isSupported());
        if(needDatabase){panel.add(new JLabel(tr("Contraseña de base de datos:")),g);g.gridx=1;g.weightx=1;panel.add(databasePassword,g);g.gridx=1;g.gridy++;panel.add(rememberDatabase,g);g.gridy++;}
        if(needSsh){g.gridx=0;g.weightx=0;panel.add(new JLabel(profile.ssh().authentication()==SshConfig.Authentication.PRIVATE_KEY?"Frase de clave SSH:":"Contraseña SSH:"),g);g.gridx=1;g.weightx=1;panel.add(sshPassword,g);g.gridy++;panel.add(rememberSsh,g);}
        if (saved.unreadable()) {
            g.gridx=0;g.gridy++;g.gridwidth=2;
            panel.add(new JLabel(tr("No se pudo leer una clave guardada. Puedes ingresarla de nuevo.")),g);
        }
        if (rejectedEmptyPassword) {
            g.gridx = 0; g.gridy++; g.gridwidth = 2;
            panel.add(new JLabel(tr("El servidor rechazó el intento sin contraseña. Ingresa la contraseña del perfil.")), g);
        }
        rememberDatabase.setEnabled(SecretStore.isSupported());rememberSsh.setEnabled(SecretStore.isSupported());
        if(JOptionPane.showConfirmDialog(DialogPosition.owner(this),panel,tr("Conectar"),JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION){
            databasePassword.setText("");
            sshPassword.setText("");
            clearCredential(databaseSecret);
            clearCredential(sshSecret);
            return;
        }
        if(needDatabase)databaseSecret=databasePassword.getPassword();if(needSsh)sshSecret=sshPassword.getPassword();
        databasePassword.setText("");
        sshPassword.setText("");
        connect(profile,databaseSecret,sshSecret,needDatabase ? rememberDatabase.isSelected() : keepDatabasePreference,
                needSsh ? rememberSsh.isSelected() : keepSshPreference, !rejectedEmptyPassword);
    }

    private void connect(ConnectionProfile profile,char[] password,char[] sshSecret,boolean rememberAfterSuccess,boolean rememberSshAfterSuccess) {
        connect(profile, password, sshSecret, rememberAfterSuccess, rememberSshAfterSuccess, true);
    }

    private void connect(ConnectionProfile profile, char[] password, char[] sshSecret, boolean rememberAfterSuccess,
                         boolean rememberSshAfterSuccess, boolean allowPasswordRetry) {
        if (!connectingProfiles.add(profile.id())) {
            clearCredential(password);
            clearCredential(sshSecret);
            return;
        }
        boolean reconnecting = interruptedConnections.containsKey(profile.id());
        char[] savedCandidate = rememberAfterSuccess ? Arrays.copyOf(password, password.length) : new char[0];
        char[] savedSshCandidate=rememberSshAfterSuccess?Arrays.copyOf(sshSecret,sshSecret.length):new char[0];
        setStatus(new Object[]{UiLanguage.key("Conectando a "), profile.name(), "…"});
        setBusy(true);
        connectButton.setEnabled(false);
        new SwingWorker<JdbcSession, Void>() {
            private char[] sshForRetry;
            private Exception saveFailure;
            private Exception sshSaveFailure;

            @Override protected JdbcSession doInBackground() throws Exception {
                try {
                    JdbcSession opened = JdbcSession.open(profile,password,sshSecret, value -> SwingUtilities.invokeLater(() -> {
                        busyBar.setIndeterminate(false);
                        busyBar.setStringPainted(true);
                        busyBar.setValue(value);
                        busyBar.setString(value + "%");
                        setStatus(value < 100
                                ? tr("Descargando adaptador oficial de ") + profile.type().displayName() + "…"
                                : tr("Adaptador verificado; conectando a ") + profile.name() + "…");
                    }));
                    if (!PostgresSupport.needsDatabaseSelection(profile)) return saveConnectedCredentials(opened);
                    List<String> databases;
                    try (opened) {
                        databases = PostgresSupport.databases(opened.connection());
                    }
                    String[] selected = new String[1];
                    SwingUtilities.invokeAndWait(() -> selected[0] = DatabaseSelectionDialog.choose(
                            MainFrame.this, profile.username(), databases));
                    if (selected[0] == null) return null;
                    return saveConnectedCredentials(JdbcSession.open(PostgresSupport.withDatabase(profile, selected[0]),password,sshSecret,null));
                } catch (Exception error) {
                    if (allowPasswordRetry && password.length == 0 && profile.authenticationMode() == AuthenticationMode.DATABASE
                            && (profile.type() == DatabaseType.MYSQL || profile.type() == DatabaseType.MARIADB)
                            && ConnectionDialog.mysqlRejectedBlankPassword(error)) {
                        sshForRetry = sshSecret.clone();
                    }
                    throw error;
                }
                finally { Arrays.fill(password, '\0');Arrays.fill(sshSecret,'\0'); }
            }

            private JdbcSession saveConnectedCredentials(JdbcSession opened) {
                if (rememberAfterSuccess) {
                    try { secretStore.save(profile.id(), savedCandidate); }
                    catch (Exception error) { saveFailure = error; }
                }
                if (rememberSshAfterSuccess) {
                    try { secretStore.save(SshConfig.secretId(profile.id()), savedSshCandidate); }
                    catch (Exception error) { sshSaveFailure = error; }
                }
                return opened;
            }

            @Override protected void done() {
                try {
                    JdbcSession next = get();
                    if (next == null) {
                        setStatus(new Object[]{UiLanguage.key("Conexión cancelada: no se seleccionó una base de datos.")});
                        return;
                    }
                    JdbcSession previous = sessions.put(profile.id(), next);
                    removeInterruptedNode(profile.id());
                    if (previous != null && previous != next) {
                        removeConnectionNode(previous);
                        removeWorkspaceTabs(previous);
                        closeSpecificSession(previous);
                    }
                    scheduledTasks.credentials(profile.id(),savedCandidate);
                    if (saveFailure != null || sshSaveFailure != null) {
                        String message = tr("La conexión se abrió. El almacén seguro no pudo guardar una credencial.");
                        if (saveFailure != null) message += "\n" + tr("Contraseña de base de datos:") + " " + rootCause(saveFailure).getMessage();
                        if (sshSaveFailure != null) message += "\n" + tr("Contraseña SSH:") + " " + rootCause(sshSaveFailure).getMessage();
                        JOptionPane.showMessageDialog(DialogPosition.owner(MainFrame.this), message,
                                tr("Contraseña no guardada"), JOptionPane.WARNING_MESSAGE);
                    }
                    activateSession(next);
                    showObjectsAfterConnection();
                    setStatus(new Object[]{UiLanguage.key(reconnecting ? "Conexión recuperada: " : "Conectado a "), next.profile().name()});
                    refreshConnectionObjects(next);
                    if (guidedConnections.remove(profile.id())) showConnectedSteps(next);
                } catch (Exception ex) {
                    if (sshForRetry != null) {
                        SwingUtilities.invokeLater(() -> {
                            if (!isDisplayable() || !java.util.Collections.list(profileModel.elements()).contains(profile)) {
                                clearCredential(sshForRetry);
                                return;
                            }
                            setStatus(new Object[]{UiLanguage.key("Ingresa la contraseña para reconectar.")});
                            connectWithCredentials(profile, new SavedConnectionCredentials(null, sshForRetry, false), true, false,
                                    rememberSshAfterSuccess);
                        });
                    } else if (reconnecting && CatalogConnectionFailure.isTransportFailure(ex)) {
                        setStatus(new Object[]{UiLanguage.key("El servidor sigue sin responder: "), profile.name(),
                                ". ", UiLanguage.key("Pulsa Actualizar para volver a intentar.")});
                    } else {
                        JOptionPane.showMessageDialog(DialogPosition.owner(MainFrame.this),
                                ConnectionDialog.connectionFailureMessage(ex), tr("No se pudo conectar"), JOptionPane.ERROR_MESSAGE);
                        setStatus(new Object[]{UiLanguage.key("Error de conexión")});
                    }
                } finally {
                    connectingProfiles.remove(profile.id());
                    Arrays.fill(savedCandidate, '\0');
                    Arrays.fill(savedSshCandidate,'\0');
                    busyBar.setIndeterminate(true);
                    busyBar.setStringPainted(false);
                    busyBar.setValue(0);
                    updateConnectionActions();
                    setBusy(false);
                }
            }
        }.execute();
    }

    /** Keeps the successful connection flow focused on the objects it just loaded. */
    void showObjectsAfterConnection() {
        if (navigator.getTabCount() > 1) navigator.setSelectedIndex(1);
    }

    private void disconnect() {
        if (session == null) return;
        if(!queryPanel.confirmDiscardResults(session))return;
        JdbcSession closing = session;
        sessions.remove(closing.profile().id());
        closeSpecificSession(closing);
        removeConnectionNode(closing);
        removeWorkspaceTabs(closing);
        session = sessions.values().stream().findFirst().orElse(null);
        queryPanel.setSession(session);
        searchGeneration++;
        objectSearch.setText("");
        if (session == null) {
            objectRoot.removeAllChildren();
            objectModel.reload();
            setTitle(com.nexodb.util.ProductBrand.TITLE);
            setStatus(new Object[]{UiLanguage.key("Sin conexiones activas")});
        } else {
            activateSession(session);
            setStatus(new Object[]{UiLanguage.key("Conexión activa: "), session.profile().name()});
        }
        updateExplorerEngine(session);
        updateConnectionActions();
    }

    private void closeSession() {
        if (session == null) return;
        JdbcSession closing = session;
        sessions.remove(closing.profile().id());
        closeSpecificSession(closing);
        session = null;
    }

    private void closeSpecificSession(JdbcSession target) {
        try { target.close(); }
        catch (Exception e) { setStatus(new Object[]{UiLanguage.key("Conexión cerrada con advertencias")}); }
    }

    private LazyNode findConnectionNode(String profileId) {
        return findConnectionNode(objectRoot, profileId);
    }

    private LazyNode findConnectionNode(DefaultMutableTreeNode parent, String profileId) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            Object child = parent.getChildAt(i);
            if (!(child instanceof LazyNode node)) continue;
            if (node.nodeSession() != null && node.nodeSession().profile().id().equals(profileId)) return node;
            LazyNode nested = findConnectionNode(node, profileId);
            if (nested != null) return nested;
        }
        return null;
    }

    private LazyNode engineGroup(DatabaseType type, boolean create) {
        String key = "engine:" + (type == null ? DatabaseType.GENERIC.name() : type.name());
        for (int i = 0; i < objectRoot.getChildCount(); i++) {
            Object child = objectRoot.getChildAt(i);
            if (child instanceof LazyNode node && node.item().kind() == SchemaItem.Kind.SERVER_CATEGORY
                    && key.equalsIgnoreCase(node.item().detail())) return node;
        }
        if (!create) return null;
        DatabaseType engine = type == null ? DatabaseType.GENERIC : type;
        LazyNode group = new LazyNode(new SchemaItem(SchemaItem.Kind.SERVER_CATEGORY, "", "",
                engine.displayName(), key), true, null);
        objectModel.insertNodeInto(group, objectRoot, objectRoot.getChildCount());
        return group;
    }

    private void updateEngineGroups() {
        Map<DatabaseType, Integer> counts = new EnumMap<>(DatabaseType.class);
        for (JdbcSession open : sessions.values()) counts.merge(open.profile().type(), 1, Integer::sum);
        for (int i = objectRoot.getChildCount() - 1; i >= 0; i--) {
            Object child = objectRoot.getChildAt(i);
            if (!(child instanceof LazyNode group) || group.item().detail() == null
                    || !group.item().detail().toLowerCase(Locale.ROOT).startsWith("engine:")) continue;
            String name = group.item().detail().substring("engine:".length());
            DatabaseType type;
            try { type = DatabaseType.valueOf(name.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException ignored) { type = DatabaseType.GENERIC; }
            int count = counts.getOrDefault(type, 0);
            if (count == 0 && group.getChildCount() == 0) objectModel.removeNodeFromParent(group);
            else {
                group.setUserObject(new SchemaItem(SchemaItem.Kind.SERVER_CATEGORY, "", "",
                        type.displayName() + " (" + count + ")", group.item().detail()));
                objectModel.nodeChanged(group);
            }
        }
        updateConnectionCountLabel();
    }

    private void updateConnectionCountLabel() {
        if (connectionCountLabel == null) return;
        int count = sessions.size();
        UiLanguage.text(connectionCountLabel, UiLanguage.key("Conexiones: " + count));
        connectionCountLabel.setToolTipText(tr("Total de conexiones abiertas: ") + count);
    }

    private void removeConnectionNode(JdbcSession target) {
        if (target == null) return;
        LazyNode node = findConnectionNode(target.profile().id());
        if (node != null && node.getParent() != null) objectModel.removeNodeFromParent(node);
        updateEngineGroups();
        objectRoot.setUserObject(new SchemaItem(SchemaItem.Kind.ROOT, "", "",
                sessions.isEmpty() ? tr("Conexiones activas") : tr("Conexiones activas (") + sessions.size() + ")", ""));
        objectModel.nodeChanged(objectRoot);
    }

    private void removeWorkspaceTabs(JdbcSession target) {
        for (int i = workspaceTabs.getTabCount() - 1; i >= 1; i--) {
            Component component = workspaceTabs.getComponentAt(i);
            if (component instanceof TableWorkbenchPanel panel && panel.session() == target) workspaceTabs.remove(i);
        }
    }

    private void closeAllSessions() {
        scheduledTasks.close();
        for (JdbcSession open : new ArrayList<>(sessions.values())) closeSpecificSession(open);
        sessions.clear();
        session = null;
    }

    private void activateSession(JdbcSession target) {
        if (target == null || !target.isOpen()) return;
        boolean changed = session != target;
        session = target;
        updateExplorerEngine(target);
        if (changed) {
            searchGeneration++;
            objectSearch.setText("");
            queryPanel.setSession(target);
        }
        selectProfile(target.profile().id());
        setTitle("AdisDB — " + target.profile().name());
        updateConnectionActions();
    }

    private void updateExplorerEngine(JdbcSession target) {
        if (explorerEngineBadge == null) return;
        if (target == null || !target.isOpen()) {
            explorerEngineBadge.setText(tr("Sin conexión"));
            explorerEngineBadge.setIcon(IconFactory.of(IconFactory.Kind.CONNECT, 14));
            explorerEngineBadge.setToolTipText(null);
            return;
        }
        DatabaseType type = target.profile().type();
        explorerEngineBadge.setText(type.displayName());
        explorerEngineBadge.setIcon(DatabaseExplorerIcons.engine(type, 16));
        String endpoint = target.profile().host();
        if (target.profile().port() > 0) endpoint += ":" + target.profile().port();
        explorerEngineBadge.setToolTipText(endpoint.isBlank() ? type.displayName() : type.displayName() + " · " + endpoint);
    }

    private String interruptedNodeId(Object node) {
        for (var entry : interruptedConnections.entrySet()) {
            if (entry.getValue().node() == node) return entry.getKey();
        }
        return null;
    }

    private void retryConnection(String id) {
        for (int i = 0; i < profileModel.size(); i++) {
            var profile = profileModel.get(i);
            if (!profile.id().equals(id)) continue;
            connectProfile(profile);
            return;
        }
        removeInterruptedNode(id);
    }

    private void removeInterruptedNode(String id) {
        InterruptedConnection interrupted = interruptedConnections.remove(id);
        if (interrupted == null) return;
        if (interrupted.node().getParent() != null) objectModel.removeNodeFromParent(interrupted.node());
        updateEngineGroups();
        updateConnectionActions();
    }

    private void sessionInterrupted(JdbcSession target) {
        String id = target.profile().id();
        if (!sessions.remove(id, target)) return;
        boolean active = session == target;
        LazyNode old = findConnectionNode(id);
        boolean selected = old != null && objectTree.getSelectionPath() != null
                && new TreePath(old.getPath()).isDescendant(objectTree.getSelectionPath());
        if (old != null && old.getParent() != null) objectModel.removeNodeFromParent(old);
        var group = engineGroup(target.profile().type(), true);
        var interrupted = new LazyNode(new SchemaItem(SchemaItem.Kind.ROOT, "", "", target.profile().name(),
                tr("Conexión interrumpida · Actualizar para reconectar")), true);
        String database = target.profile().database();
        var closed = java.util.concurrent.CompletableFuture.runAsync(() -> {
            try { target.close(); } catch (Exception ignored) { /* The transport was already closed. */ }
        });
        interruptedConnections.put(id, new InterruptedConnection(database, interrupted, closed));
        objectModel.insertNodeInto(interrupted, group, group.getChildCount());
        updateEngineGroups();
        if (active) {
            session = null;
            queryPanel.detachInterruptedSession();
            searchGeneration++;
            objectSearch.setText("");
            updateExplorerEngine(null);
            setTitle(com.nexodb.util.ProductBrand.TITLE);
        }
        if (active || selected) {
            objectTree.expandPath(new TreePath(group.getPath()));
            objectTree.setSelectionPath(new TreePath(interrupted.getPath()));
        }
        setStatus(new Object[]{UiLanguage.key("Se perdió la conexión con "), target.profile().name(),
                ". ", UiLanguage.key("Pulsa Actualizar para reconectar esta sesión.")});
        updateConnectionActions();
    }

    private void refreshObjects() {
        String interruptedId = navigator.getSelectedIndex() == 1
                ? interruptedNodeId(objectTree.getLastSelectedPathComponent()) : null;
        if (interruptedId == null && (session == null || navigator.getSelectedIndex() == 0)) {
            ConnectionProfile selected = profileList.getSelectedValue();
            if (selected != null && interruptedConnections.containsKey(selected.id())) interruptedId = selected.id();
            else if (session == null && interruptedConnections.size() == 1)
                interruptedId = interruptedConnections.keySet().iterator().next();
        }
        if (interruptedId != null) {
            retryConnection(interruptedId);
            return;
        }
        if (session == null) return;
        refreshConnectionObjects(session);
    }

    private void refreshConnectionObjects(JdbcSession target) {
        if (target == null || sessions.get(target.profile().id()) != target) return;
        if (!target.isOpen()) {
            sessionInterrupted(target);
            return;
        }
        if (!loadingCatalogs.add(target)) return;
        LazyNode connectionNode = findConnectionNode(target.profile().id());
        if (connectionNode == null) {
            connectionNode = new LazyNode(new SchemaItem(SchemaItem.Kind.ROOT, "", "", target.profile().name(),
                    target.profile().host() + (target.profile().port() > 0 ? ":" + target.profile().port() : "")), true, target);
            LazyNode group = engineGroup(target.profile().type(), true);
            objectModel.insertNodeInto(connectionNode, group, group.getChildCount());
            updateEngineGroups();
        }
        LazyNode finalConnectionNode = connectionNode;
        finalConnectionNode.removeAllChildren();
        finalConnectionNode.add(new LazyNode(new SchemaItem(SchemaItem.Kind.COLUMN, "", "", tr("Cargando objetos…"), ""), true, target));
        objectModel.reload(finalConnectionNode);
        setBusy(true);
        new SwingWorker<List<SchemaItem>, Void>() {
            @Override protected List<SchemaItem> doInBackground() throws Exception {
                return CatalogConnectionFailure.read(target.connection(), () -> loadSchemas(target));
            }
            @Override protected void done() {
                try {
                    if (sessions.get(target.profile().id()) != target) return;
                    List<SchemaItem> schemas = get();
                    finalConnectionNode.removeAllChildren();
                    if (target.profile().type() == DatabaseType.SQLSERVER) {
                        LazyNode databases = new LazyNode(new SchemaItem(SchemaItem.Kind.SERVER_CATEGORY, "", "", "Bases de datos", "databases"), false, target);
                        databases.add(placeholder(target));
                        finalConnectionNode.add(databases);
                        addServerCategory(finalConnectionNode, target, "Seguridad", "security");
                        addServerCategory(finalConnectionNode, target, "Objetos de servidor", "server_objects");
                        addServerCategory(finalConnectionNode, target, "Replicación", "replication");
                        addServerCategory(finalConnectionNode, target, "Alta disponibilidad de Always On", "always_on");
                        addServerCategory(finalConnectionNode, target, "Administración", "administration");
                        addServerCategory(finalConnectionNode, target, "Agente SQL Server", "agent");
                        addServerCategory(finalConnectionNode, target, "Generador de eventos XEvent", "xevent");
                    } else {
                        // Match the native explorers: catalogs are grouped
                        // under a first-level "Bases de datos" branch for
                        // every engine, including SQLite's single main file.
                        LazyNode databases = new LazyNode(new SchemaItem(SchemaItem.Kind.SERVER_CATEGORY,
                                "", "", tr("Bases de datos"), "databases"), false, target);
                        databases.add(placeholder(target));
                        finalConnectionNode.add(databases);
                    }
                    objectRoot.setUserObject(new SchemaItem(SchemaItem.Kind.ROOT, "", "", tr("Conexiones activas (") + sessions.size() + ")", ""));
                    objectModel.reload(finalConnectionNode);
                    objectTree.expandRow(0);
                    if (finalConnectionNode.getParent() instanceof LazyNode group) {
                        objectTree.expandPath(new TreePath(group.getPath()));
                    }
                    objectTree.expandPath(new TreePath(finalConnectionNode.getPath()));
                    if (finalConnectionNode.getChildCount() > 0
                            && finalConnectionNode.getChildAt(0) instanceof LazyNode databases) {
                        objectTree.expandPath(new TreePath(databases.getPath()));
                    }
                    if (session == target) queryPanel.refreshCompletions();
                    setStatus(new Object[]{(target.profile().name()), " · ", schemas.size(), UiLanguage.key(" esquemas cargados")});
                } catch (Exception ex) {
                    if (catalogReadFailed(target, ex)) return;
                    finalConnectionNode.removeAllChildren();
                    boolean transport = CatalogConnectionFailure.isTransportFailure(ex);
                    finalConnectionNode.add(new LazyNode(new SchemaItem(SchemaItem.Kind.COLUMN, "", "",
                            tr(transport ? "Pulsa Actualizar para volver a intentar" : "Error al cargar objetos"), ""), true, target));
                    objectModel.reload(finalConnectionNode);
                    if (!transport) showError(tr("No se pudo leer el catálogo"), rootCause(ex));
                } finally {
                    loadingCatalogs.remove(target);
                    setBusy(false);
                }
            }
        }.execute();
    }

    private boolean catalogReadFailed(JdbcSession target, Exception error) {
        if (sessions.get(target.profile().id()) != target) return true;
        if (error.getCause() instanceof CatalogConnectionFailure) {
            sessionInterrupted(target);
            return true;
        }
        if (CatalogConnectionFailure.isTransportFailure(error)) {
            setStatus(new Object[]{UiLanguage.key("Se interrumpió la lectura del catálogo de "), target.profile().name(),
                    ". ", UiLanguage.key("Pulsa Actualizar para volver a intentar.")});
        }
        return false;
    }

    private void addServerCategory(LazyNode parent, JdbcSession target, String name, String key) {
        LazyNode category = new LazyNode(new SchemaItem(SchemaItem.Kind.SERVER_CATEGORY, "", "", name, key), false, target);
        category.add(placeholder(target));
        parent.add(category);
    }

    private void searchObjects() {
        if (session == null || !session.isOpen()) return;
        String query = objectSearch.getText().trim();
        if (query.isBlank()) return;
        String database = queryPanel.activeDatabase();
        if (database.isBlank()) {
            searchResultModel.clear();
            searchResultModel.addElement(new SchemaItem(SchemaItem.Kind.TABLE, "", "", "Selecciona una base", ""));
            setStatus(new Object[]{UiLanguage.key("Selecciona una base antes de buscar objetos")});
            return;
        }
        int generation = ++searchGeneration;
        searchResultModel.clear();
        searchResultModel.addElement(new SchemaItem(SchemaItem.Kind.TABLE, "", "", tr("Buscando…"), ""));
        setBusy(true);
        new SwingWorker<List<SchemaItem>, Void>() {
            @Override protected List<SchemaItem> doInBackground() throws Exception {
                DatabaseMetaData metadata = session.connection().getMetaData();
                String escape = metadata.getSearchStringEscape();
                String pattern = query;
                if (escape != null && !escape.isEmpty()) {
                    pattern = pattern.replace(escape, escape + escape).replace("%", escape + "%").replace("_", escape + "_");
                }
                List<SchemaItem> matches = new ArrayList<>();
                boolean catalogMode = session.profile().type() == DatabaseType.MYSQL || session.profile().type() == DatabaseType.MARIADB;
                boolean postgres = session.profile().type() == DatabaseType.POSTGRESQL;
                String catalog = catalogMode || postgres ? database : null;
                String schema = catalogMode || postgres ? null : database;
                try (ResultSet rs = metadata.getTables(catalog, schema, "%" + pattern + "%", new String[]{"TABLE", "VIEW"})) {
                    while (rs.next() && matches.size() < 300) {
                        String name = rs.getString("TABLE_NAME");
                        if (!containsIgnoreCase(name, query)) continue;
                        String type = rs.getString("TABLE_TYPE");
                        SchemaItem.Kind kind = "VIEW".equalsIgnoreCase(type) ? SchemaItem.Kind.VIEW : SchemaItem.Kind.TABLE;
                        matches.add(new SchemaItem(kind, rs.getString("TABLE_CAT"), rs.getString("TABLE_SCHEM"), name,
                                kind == SchemaItem.Kind.VIEW ? tr("Vista") : tr("Tabla")));
                    }
                }
                try (ResultSet rs = metadata.getProcedures(catalog, schema, "%" + pattern + "%")) {
                    while (rs.next() && matches.size() < 300) {
                        String name = rs.getString("PROCEDURE_NAME");
                        if (containsIgnoreCase(name, query)) matches.add(new SchemaItem(SchemaItem.Kind.PROCEDURE,
                                rs.getString("PROCEDURE_CAT"), rs.getString("PROCEDURE_SCHEM"), name, tr("Procedimiento almacenado")));
                    }
                } catch (SQLException ignored) {
                }
                try (ResultSet rs = metadata.getFunctions(catalog, schema, "%" + pattern + "%")) {
                    while (rs.next() && matches.size() < 300) {
                        String name = rs.getString("FUNCTION_NAME");
                        if (containsIgnoreCase(name, query)) matches.add(new SchemaItem(SchemaItem.Kind.FUNCTION,
                                rs.getString("FUNCTION_CAT"), rs.getString("FUNCTION_SCHEM"), name, tr("Función")));
                    }
                } catch (SQLException ignored) {
                }
                if (catalogMode && matches.size() < 300) {
                    String sql = "SELECT TRIGGER_NAME, 'TRIGGER' FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=? "
                            + "UNION ALL SELECT EVENT_NAME, 'EVENT' FROM information_schema.EVENTS WHERE EVENT_SCHEMA=?";
                    try (PreparedStatement statement = session.connection().prepareStatement(sql)) {
                        statement.setString(1, database);
                        statement.setString(2, database);
                        try (ResultSet rs = statement.executeQuery()) {
                            while (rs.next() && matches.size() < 300) {
                                String name = rs.getString(1);
                                if (!containsIgnoreCase(name, query)) continue;
                                SchemaItem.Kind kind = "TRIGGER".equals(rs.getString(2)) ? SchemaItem.Kind.TRIGGER : SchemaItem.Kind.EVENT;
                                matches.add(new SchemaItem(kind, database, null, name,
                                        kind == SchemaItem.Kind.TRIGGER ? "Trigger" : tr("Evento")));
                            }
                        }
                    }
                }
                matches.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
                return matches;
            }

            @Override protected void done() {
                try {
                    if (generation != searchGeneration) return;
                    searchResultModel.clear();
                    for (SchemaItem item : get()) searchResultModel.addElement(item);
                    if (searchResultModel.isEmpty()) {
                        searchResultModel.addElement(new SchemaItem(SchemaItem.Kind.TABLE, "", "", tr("Sin resultados"), query));
                    }
                    setStatus(new Object[]{(searchResultModel.size()), UiLanguage.key(" coincidencias en "), database, UiLanguage.key(" para “"), query, "”"});
                } catch (Exception error) {
                    if (generation == searchGeneration) {
                        searchResultModel.clear();
                        searchResultModel.addElement(new SchemaItem(SchemaItem.Kind.TABLE, "", "", tr("Error al buscar"), rootCause(error).getMessage()));
                    }
                } finally {
                    setBusy(false);
                }
            }
        }.execute();
    }

    private static boolean containsIgnoreCase(String value, String query) {
        return value != null && value.toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT));
    }

    private void addSchemaGroups(LazyNode schemaNode, JdbcSession target) {
        SchemaItem schema = schemaNode.item();
        if (target.profile().type() == DatabaseType.SQLSERVER) {
            // Keep the SSMS order: tables and views belong directly to the
            // database, while programmable objects live under Programación.
            for (SchemaItem.Kind kind : List.of(SchemaItem.Kind.TABLES, SchemaItem.Kind.VIEWS)) {
                LazyNode group = new LazyNode(new SchemaItem(kind, schema.catalog(), schema.schema(), groupLabel(kind), ""), false, target);
                group.add(placeholder(target));
                schemaNode.add(group);
            }
            // Database-level folders exposed by SSMS. They are deliberately
            // separate from the server-level folders so each database keeps
            // the same visual hierarchy as Object Explorer.
            addSqlServerDatabaseCategory(schemaNode, target, "Diagramas de base de datos", "database_diagrams");
            addSqlServerDatabaseCategory(schemaNode, target, "Recursos externos", "external_resources");
            addSqlServerDatabaseCategory(schemaNode, target, "Sinónimos", "synonyms");
            LazyNode programming = new LazyNode(new SchemaItem(SchemaItem.Kind.SERVER_CATEGORY,
                    schema.catalog(), schema.schema(), tr("Programación"), "programming"), false, target);
            programming.add(placeholder(target));
            schemaNode.add(programming);
            addSqlServerDatabaseCategory(schemaNode, target, "Almacén de consultas", "query_store");
            addSqlServerDatabaseCategory(schemaNode, target, "Service Broker", "service_broker");
            addSqlServerDatabaseCategory(schemaNode, target, "Almacenamiento", "storage");
            addSqlServerDatabaseCategory(schemaNode, target, "Seguridad", "database_security");
            return;
        }
        if (target.profile().type() == DatabaseType.POSTGRESQL) {
            addPostgresGroups(schemaNode, target);
            return;
        }
        if (target.profile().type() == DatabaseType.ORACLE) {
            addOracleGroups(schemaNode, target);
            return;
        }
        if (target.profile().type() == DatabaseType.MONGODB) {
            addGroup(schemaNode, target, new SchemaItem(SchemaItem.Kind.TABLES,
                    schema.catalog(), schema.schema(), com.nexodb.db.MongoCatalogSupport.collectionLabel(), ""));
            return;
        }
        // SQLite has tables, views, indexes and triggers, but no native
        // stored procedures, functions or server events.  Do not expose
        // JDBC folders that the SQLite driver cannot implement.
        if (target.profile().type() == DatabaseType.SQLITE) {
            for (SchemaItem.Kind kind : List.of(SchemaItem.Kind.TABLES, SchemaItem.Kind.VIEWS,
                    SchemaItem.Kind.TRIGGERS)) {
                addGroup(schemaNode, target, new SchemaItem(kind, schema.catalog(), schema.schema(), groupLabel(kind), ""));
            }
            return;
        }
        for (SchemaItem.Kind kind : List.of(SchemaItem.Kind.TABLES, SchemaItem.Kind.VIEWS,
                SchemaItem.Kind.PROCEDURES, SchemaItem.Kind.FUNCTIONS,
                SchemaItem.Kind.TRIGGERS, SchemaItem.Kind.EVENTS)) {
            LazyNode group = new LazyNode(new SchemaItem(kind, schema.catalog(), schema.schema(), groupLabel(kind), ""), false, target);
            group.add(placeholder(target));
            schemaNode.add(group);
        }
    }

    private void addPostgresGroups(LazyNode schemaNode, JdbcSession target) {
        SchemaItem schema = schemaNode.item();
        for (SchemaItem.Kind kind : List.of(SchemaItem.Kind.TABLES, SchemaItem.Kind.VIEWS,
                SchemaItem.Kind.PROCEDURES, SchemaItem.Kind.FUNCTIONS, SchemaItem.Kind.TRIGGERS)) {
            addGroup(schemaNode, target, new SchemaItem(kind, schema.catalog(), schema.schema(), groupLabel(kind), ""));
        }
        for (String[] item : new String[][]{
                {"Vistas materializadas", "pg_materialized_views"}, {"Secuencias", "pg_sequences"},
                {"Tipos", "pg_types"}, {"Dominios", "pg_domains"},
                {"Tablas externas", "pg_foreign_tables"}, {"Extensiones", "pg_extensions"}}) {
            addSqlServerDatabaseCategory(schemaNode, target, item[0], item[1]);
        }
    }

    private void addOracleGroups(LazyNode schemaNode, JdbcSession target) {
        SchemaItem schema = schemaNode.item();
        for (SchemaItem.Kind kind : List.of(SchemaItem.Kind.TABLES, SchemaItem.Kind.VIEWS,
                SchemaItem.Kind.PROCEDURES, SchemaItem.Kind.FUNCTIONS, SchemaItem.Kind.TRIGGERS)) {
            addGroup(schemaNode, target, new SchemaItem(kind, schema.catalog(), schema.schema(), groupLabel(kind), ""));
        }
        for (String[] item : new String[][]{
                {"Vistas materializadas", "ora_materialized_views"}, {"Secuencias", "ora_sequences"},
                {"Packages", "ora_packages"}, {"Sinónimos", "ora_synonyms"},
                {"Tipos", "ora_types"}, {"Jobs", "ora_jobs"}}) {
            addSqlServerDatabaseCategory(schemaNode, target, item[0], item[1]);
        }
    }

    private void addGroup(LazyNode parent, JdbcSession target, SchemaItem item) {
        LazyNode group = new LazyNode(item, false, target);
        group.add(placeholder(target));
        parent.add(group);
    }

    private void addSqlServerDatabaseCategory(LazyNode parent, JdbcSession target, String label, String key) {
        LazyNode category = new LazyNode(new SchemaItem(SchemaItem.Kind.SERVER_CATEGORY,
                parent.item().catalog(), parent.item().schema(), tr(label), key), false, target);
        category.add(placeholder(target));
        parent.add(category);
    }

    private List<SchemaItem> loadSqlServerCategory(JdbcSession target, SchemaItem category) throws SQLException {
        if (target.profile().type() == DatabaseType.POSTGRESQL) {
            // PostgreSQL JDBC getSchemas() lists namespaces, not databases.
            // The server-level branch must query pg_database explicitly; the
            // previous path sent the "databases" key to the native-object
            // loader and consequently rendered an empty folder over SSH.
            if ("databases".equalsIgnoreCase(category.detail())) return loadPostgresDatabases(target);
            return loadPostgresCategory(target, category);
        }
        if (target.profile().type() == DatabaseType.ORACLE) return loadOracleCategory(target, category);
        if (!"databases".equalsIgnoreCase(category.detail())) {
            String key = category.detail();
            if ("programming".equalsIgnoreCase(key)) {
                return List.of(SchemaItem.Kind.PROCEDURES,
                                SchemaItem.Kind.FUNCTIONS,
                                SchemaItem.Kind.TRIGGERS, SchemaItem.Kind.EVENTS).stream()
                        .map(kind -> new SchemaItem(kind, category.catalog(), category.schema(), groupLabel(kind), ""))
                        .toList();
            }
            if (key.endsWith("_tables")) return loadSqlServerTableCategory(target, category);
            Map<String, List<String>> children = Map.ofEntries(
                    Map.entry("database_diagrams", List.of()),
                    Map.entry("external_resources", List.of("Orígenes de datos externos", "Formatos de archivo externos")),
                    Map.entry("synonyms", List.of()),
                    Map.entry("query_store", List.of("Registros de consultas", "Estadísticas de consultas", "Almacén de planes")),
                    Map.entry("service_broker", List.of("Contratos de mensaje", "Tipos de mensaje", "Colas", "Servicios", "Rutas")),
                    Map.entry("storage", List.of("Filegroups", "Particiones", "Archivos de base de datos")),
                    Map.entry("database_security", List.of("Usuarios", "Roles de base de datos", "Esquemas")),
                    Map.entry("security", List.of("Inicios de sesión", "Roles de servidor", "Credenciales", "Proveedores de servicios criptográficos", "Auditorías", "Especificaciones de auditoría de servidor")),
                    Map.entry("server_objects", List.of("Dispositivos de copia de seguridad", "Puntos de conexión", "Servidores vinculados", "Desencadenadores")),
                    Map.entry("replication", List.of("Publicaciones locales", "Suscripciones locales")),
                    Map.entry("always_on", List.of("Grupos de disponibilidad", "Réplicas de disponibilidad", "Escuchas de grupo de disponibilidad")),
                    Map.entry("administration", List.of("Administración de directivas", "Recopilación de datos", "Resource Governor", "Eventos extendidos", "Planes de mantenimiento", "Registros de SQL Server", "Correo electrónico de base de datos", "Coordinador de transacciones distribuidas")),
                    Map.entry("agent", List.of("Trabajos", "Alertas", "Operadores", "Proxies")),
                    Map.entry("xevent", List.of("Estándar", "TSQL")));
            if ("synonyms".equalsIgnoreCase(key)) return loadSqlServerSynonyms(target, category);
            return children.getOrDefault(key, List.of()).stream()
                    .map(name -> new SchemaItem(SchemaItem.Kind.SERVER_ACTION, "", "", name, key)).toList();
        }
        return loadSchemas(target);
    }

    private List<SchemaItem> loadPostgresDatabases(JdbcSession target) throws SQLException {
        List<String> databases = com.nexodb.db.PostgresSupport.databases(target.connection());
        return databases.stream()
                .map(database -> new SchemaItem(SchemaItem.Kind.SCHEMA, database, null, database,
                        "PostgreSQL · base disponible"))
                .toList();
    }

    private List<SchemaItem> loadPostgresCategory(JdbcSession target, SchemaItem category) throws SQLException {
        String key = category.detail() == null ? "" : category.detail().toLowerCase(Locale.ROOT);
        String schema = category.schema();
        List<com.nexodb.db.SchemaObjectLister.Item> objects = switch (key) {
            case "pg_materialized_views" -> com.nexodb.db.SchemaObjectLister.listPostgresMaterializedViews(target, schema);
            case "pg_sequences" -> com.nexodb.db.SchemaObjectLister.listPostgresSequences(target, schema);
            case "pg_types" -> com.nexodb.db.SchemaObjectLister.listPostgresTypes(target, schema);
            case "pg_domains" -> com.nexodb.db.SchemaObjectLister.listPostgresDomains(target, schema);
            case "pg_foreign_tables" -> com.nexodb.db.SchemaObjectLister.listPostgresForeignTables(target, schema);
            case "pg_extensions" -> com.nexodb.db.SchemaObjectLister.listPostgresExtensions(target);
            default -> List.of();
        };
        return objects.stream().map(object -> new SchemaItem(SchemaItem.Kind.SERVER_ACTION,
                category.catalog(), object.schema(), object.name(), object.remarks())).toList();
    }

    private List<SchemaItem> loadOracleCategory(JdbcSession target, SchemaItem category) throws SQLException {
        String key = category.detail() == null ? "" : category.detail().toLowerCase(Locale.ROOT);
        String owner = category.schema();
        List<com.nexodb.db.SchemaObjectLister.Item> objects = switch (key) {
            case "ora_materialized_views" -> com.nexodb.db.SchemaObjectLister.listOracleMaterializedViews(target, owner);
            case "ora_sequences" -> com.nexodb.db.SchemaObjectLister.listOracleSequences(target, owner);
            case "ora_packages" -> com.nexodb.db.SchemaObjectLister.listOraclePackages(target, owner);
            case "ora_synonyms" -> com.nexodb.db.SchemaObjectLister.listOracleSynonyms(target, owner);
            case "ora_types" -> com.nexodb.db.SchemaObjectLister.listOracleTypes(target, owner);
            case "ora_jobs" -> com.nexodb.db.SchemaObjectLister.listOracleJobs(target, owner);
            default -> List.of();
        };
        return objects.stream().map(object -> new SchemaItem(SchemaItem.Kind.SERVER_ACTION,
                category.catalog(), object.schema(), object.name(), object.remarks())).toList();
    }

    private List<SchemaItem> loadSqlServerSynonyms(JdbcSession target, SchemaItem category) {
        String database = category.catalog();
        if (database == null || database.isBlank()) {
            try { database = target.connection().getCatalog(); } catch (SQLException ignored) { database = ""; }
        }
        if (database == null || database.isBlank()) return List.of();
        String catalog = quoteIdentifier(target, database);
        List<SchemaItem> result = new ArrayList<>();
        String sql = "SELECT SCHEMA_NAME(schema_id), name FROM " + catalog + ".sys.synonyms ORDER BY name";
        try (Statement statement = target.connection().createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) result.add(new SchemaItem(SchemaItem.Kind.SERVER_ACTION, database,
                    rs.getString(1), rs.getString(2), "synonyms"));
        } catch (SQLException ignored) {
            // SQL Server editions without synonym metadata simply show an
            // empty folder, matching SSMS when no synonyms exist.
        }
        return result;
    }

    private List<SchemaItem> loadSqlServerTableCategory(JdbcSession target, SchemaItem category) {
        String database = category.catalog();
        if (database == null || database.isBlank()) {
            try { database = target.connection().getCatalog(); } catch (SQLException ignored) { database = ""; }
        }
        if (database == null || database.isBlank()) return List.of();
        String catalog = quoteIdentifier(target, database);
        String key = category.detail() == null ? "" : category.detail().toLowerCase(Locale.ROOT);
        String predicate = switch (key) {
            case "system_tables" -> "is_ms_shipped = 1";
            case "file_tables" -> "is_filetable = 1";
            case "external_tables" -> "is_external = 1";
            case "graph_tables" -> "(is_node = 1 OR is_edge = 1)";
            case "ledger_tables" -> "ledger_type <> 0";
            default -> "1 = 0";
        };
        List<SchemaItem> result = new ArrayList<>();
        String sql = "SELECT SCHEMA_NAME(schema_id), name FROM " + catalog + ".sys.tables WHERE " + predicate + " ORDER BY name";
        try (Statement statement = target.connection().createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) result.add(new SchemaItem(SchemaItem.Kind.TABLE, database,
                    rs.getString(1), rs.getString(2), tr("Tabla")));
        } catch (SQLException ignored) {
            // is_node/is_edge/ledger_type are version-specific; an unavailable
            // feature remains an empty SSMS-style folder instead of breaking
            // the whole explorer refresh.
        }
        return result;
    }

    private List<SchemaItem> loadSchemas(JdbcSession target) throws SQLException {
        if (target.profile().type() == DatabaseType.SQLITE) return List.of(new SchemaItem(SchemaItem.Kind.SCHEMA, null, null, "main", target.profile().database()));
        DatabaseMetaData metadata = target.connection().getMetaData();
        List<SchemaItem> schemas = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        // SQL Server exposes schemas (dbo, db_datareader, ...), not databases,
        // through getSchemas().  The explorer's first level is the database
        // catalog, so use getCatalogs() explicitly for this engine.
        if (target.profile().type() == DatabaseType.SQLSERVER) {
            try (ResultSet rs = metadata.getCatalogs()) {
                while (rs.next()) {
                    String catalog = rs.getString("TABLE_CAT");
                    if (catalog == null || catalog.isBlank()) continue;
                    String key = catalog.toLowerCase(Locale.ROOT);
                    if (seen.add(key)) {
                        schemas.add(new SchemaItem(SchemaItem.Kind.SCHEMA, catalog, null, catalog, ""));
                    }
                }
            } catch (SQLException ignored) {
                // Some SQL Server drivers do not implement getCatalogs().
            }
            if (schemas.isEmpty()) {
                try (Statement statement = target.connection().createStatement();
                     ResultSet rs = statement.executeQuery("SELECT name FROM sys.databases WHERE HAS_DBACCESS(name) = 1 ORDER BY name")) {
                    while (rs.next()) {
                        String catalog = rs.getString(1);
                        if (catalog == null || catalog.isBlank()) continue;
                        String key = catalog.toLowerCase(Locale.ROOT);
                        if (seen.add(key)) {
                            schemas.add(new SchemaItem(SchemaItem.Kind.SCHEMA, catalog, null, catalog, ""));
                        }
                    }
                } catch (SQLException ignored) {
                    // Fall back to the database selected in the connection profile.
                }
            }
            if (schemas.isEmpty()) {
                String requestedDatabase = target.profile().database();
                if (requestedDatabase != null && !requestedDatabase.isBlank()) {
                    schemas.add(new SchemaItem(SchemaItem.Kind.SCHEMA, requestedDatabase, null, requestedDatabase, ""));
                }
            }
            schemas.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
            return schemas;
        }

        if (target.profile().type() == DatabaseType.MONGODB) {
            List<String> catalogs = new ArrayList<>();
            try (ResultSet rs = metadata.getCatalogs()) {
                while (rs.next()) catalogs.add(rs.getString("TABLE_CAT"));
            } catch (SQLException ignored) {
                // Atlas SQL drivers may not expose getCatalogs(); the profile database is a safe fallback.
            }
            for (String catalog : com.nexodb.db.MongoCatalogSupport.visibleDatabases(catalogs, target.profile().database())) {
                if (seen.add(catalog.toLowerCase(Locale.ROOT))) {
                    schemas.add(new SchemaItem(SchemaItem.Kind.SCHEMA, catalog, null, catalog, "MongoDB"));
                }
            }
            if (schemas.isEmpty()) {
                String database = target.profile().database();
                if (database == null || database.isBlank()) database = target.connection().getCatalog();
                for (String catalog : com.nexodb.db.MongoCatalogSupport.visibleDatabases(List.of(database), database)) {
                    schemas.add(new SchemaItem(SchemaItem.Kind.SCHEMA, catalog, null, catalog, "MongoDB"));
                }
            }
            schemas.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
            return schemas;
        }

        try (ResultSet rs = metadata.getSchemas()) {
            while (rs.next()) {
                String schema = rs.getString("TABLE_SCHEM");
                String catalog;
                try { catalog = rs.getString("TABLE_CATALOG"); } catch (SQLException ignored) { catalog = target.connection().getCatalog(); }
                String key = String.valueOf(catalog) + "|" + schema;
                if (seen.add(key)) schemas.add(new SchemaItem(SchemaItem.Kind.SCHEMA, catalog, schema, schema, catalog == null ? "" : "[" + catalog + "]"));
            }
        }
        if (schemas.isEmpty()) {
            String requestedDatabase = target.profile().database();
            try (ResultSet rs = metadata.getCatalogs()) {
                while (rs.next()) {
                    String catalog = rs.getString("TABLE_CAT");
                    if (catalog == null || catalog.isBlank()) continue;
                    if (!requestedDatabase.isBlank() && !catalog.equalsIgnoreCase(requestedDatabase)) continue;
                    if (seen.add(catalog + "|")) {
                        schemas.add(new SchemaItem(SchemaItem.Kind.SCHEMA, catalog, null, catalog, ""));
                    }
                }
            }
            if (schemas.isEmpty() && !requestedDatabase.isBlank()) {
                schemas.add(new SchemaItem(SchemaItem.Kind.SCHEMA, requestedDatabase, null, requestedDatabase, ""));
            }
        }
        if (schemas.isEmpty()) {
            String catalog = target.connection().getCatalog();
            String schema;
            try { schema = target.connection().getSchema(); } catch (SQLException ignored) { schema = null; }
            String name = schema != null && !schema.isBlank() ? schema : catalog != null && !catalog.isBlank() ? catalog : tr("Base de datos");
            schemas.add(new SchemaItem(SchemaItem.Kind.SCHEMA, catalog, schema, name, ""));
        }
        schemas.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return schemas;
    }

    private void loadNode(LazyNode node) {
        JdbcSession target = node.nodeSession();
        if (node.loaded || target == null || !target.isOpen()) return;
        node.loaded = true;
        setBusy(true);
        SchemaItem item = node.item();
        if (item.kind() == SchemaItem.Kind.SCHEMA
                && target.profile().type() == DatabaseType.POSTGRESQL
                && !isCurrentPostgresDatabase(target, item.name())) {
            node.removeAllChildren();
            node.add(new LazyNode(new SchemaItem(SchemaItem.Kind.COLUMN, item.catalog(), item.schema(),
                    tr("Usa «Usar esta base» para explorarla"),
                    tr("La sesión actual está conectada a ") + currentPostgresDatabase(target)), true, target));
            objectModel.reload(node);
            setBusy(false);
            return;
        }
        new SwingWorker<List<SchemaItem>, Void>() {
            @Override protected List<SchemaItem> doInBackground() throws Exception {
                return CatalogConnectionFailure.read(target.connection(), () -> {
                    if (item.kind() == SchemaItem.Kind.SERVER_CATEGORY) return loadSqlServerCategory(target, item);
                    if (item.kind() == SchemaItem.Kind.TABLES) return loadTables(target, item, "TABLE", SchemaItem.Kind.TABLE);
                    if (item.kind() == SchemaItem.Kind.VIEWS) return loadTables(target, item, "VIEW", SchemaItem.Kind.VIEW);
                    if (item.kind() == SchemaItem.Kind.PROCEDURES) return loadRoutines(target, item, false);
                    if (item.kind() == SchemaItem.Kind.SYSTEM_PROCEDURES) return loadRoutines(target, item, false, true);
                    if (item.kind() == SchemaItem.Kind.FUNCTIONS) return loadRoutines(target, item, true);
                    if (item.kind() == SchemaItem.Kind.TRIGGERS) return loadInformationSchemaObjects(target, item, true);
                    if (item.kind() == SchemaItem.Kind.EVENTS) return loadInformationSchemaObjects(target, item, false);
                    if (item.kind() == SchemaItem.Kind.TABLE || item.kind() == SchemaItem.Kind.VIEW) return loadColumns(target, item);
                    return List.of();
                });
            }

            @Override protected void done() {
                try {
                    if (sessions.get(target.profile().id()) != target || node.getRoot() != objectRoot) return;
                    node.removeAllChildren();
                    for (SchemaItem child : get()) {
                        boolean lazy = child.kind() == SchemaItem.Kind.TABLE || child.kind() == SchemaItem.Kind.VIEW
                                || child.kind() == SchemaItem.Kind.SERVER_CATEGORY;
                        LazyNode childNode = new LazyNode(child, !lazy, target);
                        if (child.kind() == SchemaItem.Kind.SCHEMA) addSchemaGroups(childNode, target);
                        if (lazy) childNode.add(placeholder(target));
                        node.add(childNode);
                    }
                    // Match SSMS: system stored procedures are grouped inside
                    // the stored-procedures branch instead of being mixed with
                    // user-created routines.
                    if (item.kind() == SchemaItem.Kind.PROCEDURES
                            && target.profile().type() == DatabaseType.SQLSERVER) {
                        LazyNode system = new LazyNode(new SchemaItem(SchemaItem.Kind.SYSTEM_PROCEDURES,
                                item.catalog(), item.schema(), groupLabel(SchemaItem.Kind.SYSTEM_PROCEDURES), ""), false, target);
                        system.add(placeholder(target));
                        node.add(system);
                    }
                    if (item.kind() == SchemaItem.Kind.TABLES
                            && target.profile().type() == DatabaseType.SQLSERVER) {
                        for (String[] folder : new String[][]{
                                {"Tablas del sistema", "system_tables"},
                                {"Tablas de archivos", "file_tables"},
                                {"Tablas externas", "external_tables"},
                                {"Tablas de grafos", "graph_tables"},
                                {"Tablas de libro de contabilidad", "ledger_tables"}}) {
                            LazyNode special = new LazyNode(new SchemaItem(SchemaItem.Kind.SERVER_CATEGORY,
                                    item.catalog(), item.schema(), tr(folder[0]), folder[1]), false, target);
                            special.add(placeholder(target));
                            node.add(special);
                        }
                    }
                    objectModel.reload(node);
                } catch (Exception ex) {
                    node.loaded = false;
                    if (!catalogReadFailed(target, ex) && !CatalogConnectionFailure.isTransportFailure(ex)) {
                        showError(tr("No se pudieron cargar los objetos"), rootCause(ex));
                    }
                } finally {
                    setBusy(false);
                }
            }
        }.execute();
    }

    private List<SchemaItem> loadTables(JdbcSession target, SchemaItem parent, String tableType, SchemaItem.Kind kind) throws Exception {
        List<SchemaItem> items = new ArrayList<>();
        try(JdbcSession.ReadLease lease=target.borrowReadOnly(10_000)){for(var object:com.nexodb.db.SchemaObjectLister.list(lease.session(),parent.catalog(),parent.schema(),kind==SchemaItem.Kind.VIEW))items.add(new SchemaItem(kind,object.catalog(),object.schema(),object.name(),target.profile().type()==DatabaseType.MONGODB?com.nexodb.db.MongoCatalogSupport.collectionDetail():object.remarks()));}
        return items;
    }

    private List<SchemaItem> loadRoutines(JdbcSession target, SchemaItem parent, boolean functions) throws SQLException {
        return loadRoutines(target, parent, functions, false);
    }

    private List<SchemaItem> loadRoutines(JdbcSession target, SchemaItem parent, boolean functions, boolean system) throws SQLException {
        List<SchemaItem> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (target.profile().type() == DatabaseType.SQLITE || target.profile().type() == DatabaseType.MONGODB) return items;
        if (!functions && target.profile().type() == DatabaseType.SQLSERVER) {
            for (var object : com.nexodb.db.SchemaObjectLister.listSqlServerProcedures(target, parent.catalog(), parent.schema(), system)) {
                if (seen.add(object.name().toLowerCase(Locale.ROOT))) {
                    items.add(new SchemaItem(SchemaItem.Kind.PROCEDURE, object.catalog(), object.schema(), object.name(), object.remarks()));
                }
            }
            return items;
        }
        if (target.profile().type() == DatabaseType.POSTGRESQL) {
            for (var object : com.nexodb.db.SchemaObjectLister.listPostgresRoutines(target, parent.schema(), !functions)) {
                if (seen.add(object.schema().toLowerCase(Locale.ROOT) + "\0" + object.name().toLowerCase(Locale.ROOT)
                        + "\0" + object.remarks().toLowerCase(Locale.ROOT))) {
                    items.add(new SchemaItem(functions ? SchemaItem.Kind.FUNCTION : SchemaItem.Kind.PROCEDURE,
                            object.catalog(), object.schema(), object.name(), object.remarks()));
                }
            }
            return items;
        }
        if (target.profile().type() == DatabaseType.ORACLE) {
            for (var object : com.nexodb.db.SchemaObjectLister.listOracleRoutines(target, parent.schema(), functions)) {
                String key = object.schema().toLowerCase(Locale.ROOT) + "\0" + object.name().toLowerCase(Locale.ROOT)
                        + "\0" + object.remarks().toLowerCase(Locale.ROOT);
                if (seen.add(key)) items.add(new SchemaItem(functions ? SchemaItem.Kind.FUNCTION : SchemaItem.Kind.PROCEDURE,
                        object.catalog(), object.schema(), object.name(), object.remarks()));
            }
            return items;
        }
        DatabaseMetaData metadata = target.connection().getMetaData();
        if (functions && target.profile().type() == DatabaseType.SQLSERVER) {
            for (var object : com.nexodb.db.SchemaObjectLister.listSqlServerFunctions(target, parent.catalog(), parent.schema(), false)) {
                if (seen.add(object.name().toLowerCase(Locale.ROOT))) items.add(new SchemaItem(SchemaItem.Kind.FUNCTION, object.catalog(), object.schema(), object.name(), object.remarks()));
            }
            return items;
        }
        if (functions) {
            try (ResultSet rs = metadata.getFunctions(parent.catalog(), parent.schema(), "%")) {
                while (rs.next()) {
                    String name = rs.getString("FUNCTION_NAME");
                    if (name != null && seen.add(name)) items.add(new SchemaItem(SchemaItem.Kind.FUNCTION,
                            rs.getString("FUNCTION_CAT"), rs.getString("FUNCTION_SCHEM"), name, rs.getString("REMARKS")));
                }
            } catch (SQLFeatureNotSupportedException | UnsupportedOperationException ignored) { }
        } else {
            try (ResultSet rs = metadata.getProcedures(parent.catalog(), parent.schema(), "%")) {
                while (rs.next()) {
                    String name = rs.getString("PROCEDURE_NAME");
                    if (name != null && seen.add(name)) items.add(new SchemaItem(SchemaItem.Kind.PROCEDURE,
                            rs.getString("PROCEDURE_CAT"), rs.getString("PROCEDURE_SCHEM"), name, rs.getString("REMARKS")));
                }
            } catch (SQLFeatureNotSupportedException | UnsupportedOperationException ignored) { }
        }
        items.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return items;
    }

    private List<SchemaItem> loadInformationSchemaObjects(JdbcSession target, SchemaItem parent, boolean triggers) throws SQLException {
        if (target.profile().type() == DatabaseType.SQLSERVER) {
            List<com.nexodb.db.SchemaObjectLister.Item> objects = triggers
                    ? com.nexodb.db.SchemaObjectLister.listSqlServerTriggers(target, parent.catalog(), parent.schema())
                    : com.nexodb.db.SchemaObjectLister.listSqlServerEvents(target, parent.catalog());
            return objects.stream().map(object -> new SchemaItem(triggers ? SchemaItem.Kind.TRIGGER : SchemaItem.Kind.EVENT,
                    object.catalog(), object.schema(), object.name(), object.remarks())).toList();
        }
        if (triggers && target.profile().type() == DatabaseType.POSTGRESQL) {
            return com.nexodb.db.SchemaObjectLister.listPostgresTriggers(target, parent.schema()).stream()
                    .map(object -> new SchemaItem(SchemaItem.Kind.TRIGGER, parent.catalog(), object.schema(), object.name(), object.remarks()))
                    .toList();
        }
        if (triggers && target.profile().type() == DatabaseType.ORACLE) {
            return com.nexodb.db.SchemaObjectLister.listOracleTriggers(target, parent.schema()).stream()
                    .map(object -> new SchemaItem(SchemaItem.Kind.TRIGGER, parent.catalog(), object.schema(), object.name(), object.remarks()))
                    .toList();
        }
        if (target.profile().type() != DatabaseType.MYSQL && target.profile().type() != DatabaseType.MARIADB) return List.of();
        String database = parent.catalog() != null && !parent.catalog().isBlank() ? parent.catalog() : parent.schema();
        if (database == null || database.isBlank()) return List.of();
        String sql = triggers
                ? "SELECT TRIGGER_NAME, EVENT_MANIPULATION, EVENT_OBJECT_TABLE FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=? ORDER BY TRIGGER_NAME"
                : "SELECT EVENT_NAME, STATUS, EVENT_TYPE FROM information_schema.EVENTS WHERE EVENT_SCHEMA=? ORDER BY EVENT_NAME";
        List<SchemaItem> items = new ArrayList<>();
        try (PreparedStatement statement = target.connection().prepareStatement(sql)) {
            statement.setString(1, database);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    String detail = triggers ? rs.getString(2) + " · " + rs.getString(3) : rs.getString(2) + " · " + rs.getString(3);
                    items.add(new SchemaItem(triggers ? SchemaItem.Kind.TRIGGER : SchemaItem.Kind.EVENT,
                            database, null, name, detail));
                }
            }
        }
        return items;
    }

    private List<SchemaItem> loadColumns(JdbcSession target, SchemaItem table) throws SQLException {
        List<SchemaItem> items = new ArrayList<>();
        try (ResultSet rs = target.connection().getMetaData().getColumns(table.catalog(), table.schema(), table.name(), "%")) {
            while (rs.next()) {
                String type = rs.getString("TYPE_NAME");
                int size = rs.getInt("COLUMN_SIZE");
                String nullable = rs.getInt("NULLABLE") == DatabaseMetaData.columnNoNulls ? " NOT NULL" : "";
                String detail = type + (size > 0 ? "(" + size + ")" : "") + nullable;
                items.add(new SchemaItem(SchemaItem.Kind.COLUMN, table.catalog(), table.schema(), rs.getString("COLUMN_NAME"), detail));
            }
        }
        return items;
    }

    private void showTreeMenuIfNeeded(MouseEvent event) {
        if (!event.isPopupTrigger()) return;
        TreePath path = objectTree.getPathForLocation(event.getX(), event.getY());
        if (path == null) return;
        objectTree.setSelectionPath(path);
        LazyNode node = (LazyNode) path.getLastPathComponent();
        JPopupMenu menu=objectMenu(node);
        if(menu.getComponentCount()>0)menu.show(objectTree,event.getX(),event.getY());
    }

    private JPopupMenu objectMenu(LazyNode node){
        SchemaItem item = node.item();
        JdbcSession target = node.nodeSession();
        JPopupMenu menu = new JPopupMenu();
        String interruptedId = interruptedNodeId(node);
        if (interruptedId != null) {
            JMenuItem retry = new JMenuItem(tr("Reconectar"), IconFactory.of(IconFactory.Kind.REFRESH, 16));
            retry.addActionListener(event -> retryConnection(interruptedId));
            menu.add(retry);
            return menu;
        }
        if(target!=null&&StoredObjectService.supported(target.profile().type())&&StoredObjectService.objectKind(item.kind())!=null
                &&!(target.profile().type()==DatabaseType.SQLSERVER&&(item.kind()==SchemaItem.Kind.EVENT||item.kind()==SchemaItem.Kind.EVENTS))){storedObjectMenu(menu,node);return menu;}
        if (target != null && target.profile().type() != DatabaseType.MONGODB && item.kind() == SchemaItem.Kind.TABLE) {
            tableMenu(menu, node, target, item);
            return menu;
        }
        if (item.kind() == SchemaItem.Kind.TABLE || item.kind() == SchemaItem.Kind.VIEW) {
            if (target == null || target.profile().type() != DatabaseType.MONGODB) {
                addMenu(menu, tr("Diagrama entidad-relación"), IconFactory.Kind.DIAGRAM,
                        e -> openEntityRelationshipDiagram(target, item));
            }
            addMenu(menu, tr("Abrir datos"), IconFactory.Kind.TABLE, e -> openTable(target, item, TableWorkbenchPanel.DATA));
            addMenu(menu, tr("Ver estructura"), IconFactory.Kind.COLUMN, e -> openTable(target, item, TableWorkbenchPanel.COLUMNS));
            if (target == null || target.profile().type() != DatabaseType.MONGODB) {
                addMenu(menu, tr("Ver índices"), IconFactory.Kind.KEY, e -> openTable(target, item, TableWorkbenchPanel.INDEXES));
                addMenu(menu, tr("Relaciones / claves foráneas"), IconFactory.Kind.COMPARE, e -> openTable(target, item, TableWorkbenchPanel.FOREIGN_KEYS));
            }
            addMenu(menu, tr("Ver SQL / DDL"), IconFactory.Kind.SQL, e -> openTable(target, item, TableWorkbenchPanel.DDL));
            menu.addSeparator();
            if (target == null || target.profile().type() != DatabaseType.MONGODB) {
                addMenu(menu, tr("Copiar tabla a otra base…"), IconFactory.Kind.COMPARE, e -> copyTable(target, item));
            }
            addMenu(menu, tr("Exportar datos…"), IconFactory.Kind.EXPORT, e -> exportTable(target, item));
            addMenu(menu,tr("Respaldo SQL…"),IconFactory.Kind.EXPORT,e->transferSql(false,target,item));
            addMenu(menu,tr("Importar / restaurar SQL…"),IconFactory.Kind.DATABASE,e->transferSql(true,target,item));
            menu.addSeparator();
            addMenu(menu, "SELECT en el editor", IconFactory.Kind.PLAY, e -> insertSelect(target, item));
            if (item.kind() == SchemaItem.Kind.TABLE && (target == null || target.profile().type() != DatabaseType.MONGODB)) {
                addMenu(menu, tr("Preparar INSERT"), IconFactory.Kind.ADD, e -> insertTemplate(target, "INSERT INTO " + qualifiedName(target, item) + " (...)\nVALUES (...);\n"));
                addMenu(menu, tr("Preparar UPDATE"), IconFactory.Kind.EDIT, e -> insertTemplate(target, "UPDATE " + qualifiedName(target, item) + "\nSET columna = valor\nWHERE condicion;\n"));
                addMenu(menu, tr("Preparar DELETE"), IconFactory.Kind.DELETE, e -> insertTemplate(target, "DELETE FROM " + qualifiedName(target, item) + "\nWHERE condicion;\n"));
            }
            if (item.kind() == SchemaItem.Kind.TABLE && target != null && TableMaintenance.supported(target.profile().type())) {
                menu.addSeparator();
                boolean writable = !target.profile().readOnly() && !tableMaintenanceInProgress.contains(target);
                addMenu(menu, tr("Vaciar tabla…"), IconFactory.Kind.DELETE,
                        e -> changeTable(node, TableMaintenance.EMPTY)).setEnabled(writable);
                addMenu(menu, tr("Eliminar tabla…"), IconFactory.Kind.DELETE,
                        e -> changeTable(node, TableMaintenance.DROP)).setEnabled(writable);
            } else if (item.kind() == SchemaItem.Kind.TABLE && target != null) {
                menu.addSeparator();
                addMenu(menu, tr("Administrar colección en MongoDB nativo…"), IconFactory.Kind.DATABASE,
                        e -> openNativeDataExplorer(target, item));
            }
            menu.addSeparator();
            addMenu(menu, tr("Copiar nombre completo"), IconFactory.Kind.SQL, e -> copyText(qualifiedName(target, item)));
        } else if (isProgrammableObject(item.kind())) {
            addMenu(menu, tr("Abrir definición SQL"), IconFactory.Kind.SQL, e -> openDefinition(target, item));
            if (item.kind() == SchemaItem.Kind.PROCEDURE) {
                addMenu(menu, tr("Preparar ejecución"), IconFactory.Kind.PLAY, e -> insertTemplate(target, procedureInvocation(target, item)));
            } else if (item.kind() == SchemaItem.Kind.FUNCTION) {
                addMenu(menu, tr("Preparar SELECT"), IconFactory.Kind.PLAY, e -> insertTemplate(target, functionInvocation(target, item)));
            }
            menu.addSeparator();
            addMenu(menu, tr("Copiar nombre completo"), IconFactory.Kind.SQL, e -> copyText(qualifiedName(target, item)));
        } else if (isGroup(item.kind())) {
            addMenu(menu, tr("Actualizar"), IconFactory.Kind.REFRESH, e -> refreshNode(node));
            if ((item.kind() == SchemaItem.Kind.TABLES || item.kind() == SchemaItem.Kind.VIEWS)
                    && (target == null || target.profile().type() != DatabaseType.MONGODB)) {
                addMenu(menu, tr("Diagrama entidad-relación"), IconFactory.Kind.DIAGRAM,
                        e -> openEntityRelationshipDiagram(target, item));
            }
            if (item.kind() != SchemaItem.Kind.COLUMN) {
                addMenu(menu, tr("Filtrar…"), IconFactory.Kind.FILTER, e -> filterObjectGroup(item));
                JMenu reports = new JMenu(tr("Informes"));
                reports.setIcon(IconFactory.of(IconFactory.Kind.TABLE, 16));
                JMenuItem list = new JMenuItem(tr("Lista de objetos"), IconFactory.of(IconFactory.Kind.TABLE, 16));
                list.addActionListener(e -> insertTemplate(target, "-- Lista de objetos\n" + (item.kind() == SchemaItem.Kind.TABLES ? "SELECT TABLE_SCHEMA, TABLE_NAME FROM INFORMATION_SCHEMA.TABLES ORDER BY TABLE_SCHEMA, TABLE_NAME;\n" : "SELECT TABLE_SCHEMA, TABLE_NAME, TABLE_TYPE FROM INFORMATION_SCHEMA.TABLES ORDER BY TABLE_SCHEMA, TABLE_NAME;\n")));
                reports.add(list); menu.add(reports);
            }
            if (item.kind() == SchemaItem.Kind.TABLES && (target == null || target.profile().type() != DatabaseType.MONGODB)) {
                addMenu(menu, tr("Nueva tabla…"), IconFactory.Kind.ADD,
                        e -> openTableDesigner(target, item));
                addMenu(menu, tr("Preparar CREATE TABLE"), IconFactory.Kind.ADD,
                        e -> insertTemplate(target, "CREATE TABLE " + qualifiedNamespace(target, item) + "nueva_tabla (\n    id INT NOT NULL PRIMARY KEY\n);\n"));
            }
            if (target != null && StoredObjectService.supported(target.profile().type())
                    && List.of(SchemaItem.Kind.VIEWS, SchemaItem.Kind.PROCEDURES, SchemaItem.Kind.FUNCTIONS, SchemaItem.Kind.TRIGGERS).contains(item.kind())) {
                addMenu(menu, tr("Nuevo objeto…"), IconFactory.Kind.ADD, e -> createStoredObject(target, item));
            }
            if (target != null && target.profile().type() == DatabaseType.SQLSERVER && item.kind() == SchemaItem.Kind.EVENTS) {
                addMenu(menu, tr("Preparar notificación de eventos…"), IconFactory.Kind.EVENT,
                        e -> insertTemplate(target, "-- SQL Server: notificación DDL mediante Service Broker\nCREATE EVENT NOTIFICATION [notificacion_nueva]\nON DATABASE\nFOR DDL_DATABASE_LEVEL_EVENTS\nTO SERVICE_BROKER (SERVICE_NAME = N'//TuServicio');\n"));
            }
        } else if (item.kind() == SchemaItem.Kind.SERVER_CATEGORY) {
            addMenu(menu, tr("Actualizar"), IconFactory.Kind.REFRESH, e -> refreshNode(node));
            if ("databases".equalsIgnoreCase(item.detail())) {
                addMenu(menu, tr("Nueva base de datos…"), IconFactory.Kind.DATABASE, e -> createDatabase(target));
                if (target != null && target.profile().type() != DatabaseType.MONGODB && !queryPanel.activeDatabase().isBlank()) {
                    addMenu(menu, tr("Diagrama entidad-relación"), IconFactory.Kind.DIAGRAM,
                            e -> openEntityRelationshipDiagram(target, null));
                }
            } else if ("security".equalsIgnoreCase(item.detail())) {
                addMenu(menu, tr("Administrar usuarios y permisos…"), IconFactory.Kind.USER, e -> manageUsers());
            } else if ("administration".equalsIgnoreCase(item.detail()) || "agent".equalsIgnoreCase(item.detail())) {
                addMenu(menu, tr("Abrir tareas y mantenimiento…"), IconFactory.Kind.SETTINGS, e -> openTasks(null));
                addMenu(menu, tr("Monitor del servidor…"), IconFactory.Kind.TOOLS, e -> openServerMonitor());
            } else if ("server_objects".equalsIgnoreCase(item.detail())) {
                addMenu(menu, tr("Abrir administración del motor…"), IconFactory.Kind.TOOLS, e -> openEngineAdministration());
            } else if ("replication".equalsIgnoreCase(item.detail()) || "always_on".equalsIgnoreCase(item.detail())) {
                addMenu(menu, tr("Abrir monitor del servidor…"), IconFactory.Kind.COMPARE, e -> openServerMonitor());
            } else if ("xevent".equalsIgnoreCase(item.detail())) {
                addMenu(menu, tr("Preparar sesión de eventos…"), IconFactory.Kind.EVENT,
                        e -> insertTemplate(target, "-- Sesión de Extended Events\n-- Revisa y ejecuta el script en SQL Server\nCREATE EVENT SESSION [nueva_sesion] ON SERVER\nADD EVENT sqlserver.sql_statement_completed\nADD TARGET package0.event_file (SET filename = N'eventos.xel');\nALTER EVENT SESSION [nueva_sesion] ON SERVER STATE = START;\n"));
            }
        } else if (item.kind() == SchemaItem.Kind.SERVER_ACTION) {
            serverActionMenu(menu, node, target, item);
        } else if (item.kind() == SchemaItem.Kind.SCHEMA) {
            if (target != null && target.profile().type() != DatabaseType.MONGODB) {
                databaseMenu(menu, target, item);
                return menu;
            }
            boolean relational = target == null || target.profile().type() != DatabaseType.MONGODB;
            if (relational) {
                addMenu(menu, tr("Diagrama entidad-relación"), IconFactory.Kind.DIAGRAM,
                        e -> openEntityRelationshipDiagram(target, item));
            }
            if (relational) {
                addMenu(menu, tr("Nueva tabla…"), IconFactory.Kind.ADD, e -> openTableDesigner(target, item));
                addMenu(menu,tr("Respaldo SQL…"),IconFactory.Kind.EXPORT,e->transferSql(false,target,item));
                addMenu(menu,tr("Importar / restaurar SQL…"),IconFactory.Kind.DATABASE,e->transferSql(true,target,item));
            }
            addMenu(menu, tr("Usar esta base en una consulta"), IconFactory.Kind.DATABASE,
                    e -> activateDatabase(target, item));
            if (relational) {
                addMenu(menu, tr("Copiar tablas a otra base…"), IconFactory.Kind.COMPARE,
                        e -> chooseTableToCopy(target, item));
            } else {
                addMenu(menu, tr("Explorar MongoDB nativo"), IconFactory.Kind.DATABASE,
                        e -> openNativeDataExplorer(target));
            }
            addMenu(menu, tr("Actualizar objetos"), IconFactory.Kind.REFRESH, e -> refreshConnectionObjects(target));
        } else if (item.kind() == SchemaItem.Kind.ROOT && target != null) {
            if (target.profile().type() != DatabaseType.MONGODB) {
                addMenu(menu, tr("Diagrama entidad-relación"), IconFactory.Kind.DIAGRAM,
                        e -> openEntityRelationshipDiagram(target, null));
            }
            if (target.profile().type() == DatabaseType.MONGODB) {
                addMenu(menu, tr("Explorar MongoDB nativo"), IconFactory.Kind.DATABASE,
                        e -> openNativeDataExplorer(target));
            }
            addMenu(menu, tr("Nueva consulta"), IconFactory.Kind.SQL, e -> { activateSession(target); openNewWorkspaceQuery(); });
            addMenu(menu, tr("Nueva base de datos…"), IconFactory.Kind.DATABASE, e -> createDatabase(target));
            addMenu(menu,tr("Respaldo SQL…"),IconFactory.Kind.EXPORT,e->transferSql(false,target,null));
            addMenu(menu,tr("Importar / restaurar SQL…"),IconFactory.Kind.DATABASE,e->transferSql(true,target,null));
            addMenu(menu, tr("Usar esta conexión"), IconFactory.Kind.CONNECT, e -> activateSession(target));
            addMenu(menu, tr("Actualizar objetos"), IconFactory.Kind.REFRESH, e -> refreshConnectionObjects(target));
        }
        return menu;
    }

    private void openNativeDataExplorer(JdbcSession target) {
        openNativeDataExplorer(target, null);
    }

    private void openNativeDataExplorer(JdbcSession target, SchemaItem collection) {
        if (target == null || !target.isOpen() || target.profile().type() != DatabaseType.MONGODB) return;
        NativeDataExplorerPanel panel = new NativeDataExplorerPanel(target.profile());
        if (collection != null) {
            panel.selectMongoCollection(collection.catalog() == null || collection.catalog().isBlank()
                    ? collection.schema() : collection.catalog(), collection.name());
        }
        addToolTab(tr("MongoDB nativo") + " · " + target.profile().name(),
                panel);
    }

    /** SSMS-like filter entry point; the existing asynchronous search is reused safely. */
    private void filterObjectGroup(SchemaItem group) {
        String value = JOptionPane.showInputDialog(DialogPosition.owner(this),
                tr("Escribe parte del nombre o esquema para filtrar ") + group.name() + ":", objectSearch.getText());
        if (value == null) return;
        objectSearch.setText(value.trim());
        if (value.trim().isBlank()) objectSearch.requestFocusInWindow();
    }

    private void serverActionMenu(JPopupMenu menu, LazyNode node, JdbcSession target, SchemaItem item) {
        String key = item.detail() == null ? "" : item.detail().toLowerCase(Locale.ROOT);
        IconFactory.Kind icon = serverActionIcon(key, item.name());
        addMenu(menu, tr("Abrir en una consulta"), icon,
                e -> insertTemplate(target, "-- " + item.name() + "\n"));
        switch (key) {
            case "security" -> addMenu(menu, tr("Administrar usuarios y permisos…"), IconFactory.Kind.USER, e -> manageUsers());
            case "server_objects" -> {
                addMenu(menu, tr("Abrir administración del motor…"), IconFactory.Kind.TOOLS, e -> openEngineAdministration());
                addMenu(menu, tr("Actualizar objetos del servidor"), IconFactory.Kind.REFRESH, e -> refreshConnectionObjects(target));
            }
            case "administration", "agent" -> {
                addMenu(menu, tr("Abrir tareas y mantenimiento…"), IconFactory.Kind.SETTINGS, e -> openTasks(null));
                addMenu(menu, tr("Monitor del servidor…"), IconFactory.Kind.TOOLS, e -> openServerMonitor());
            }
            case "replication", "always_on" -> addMenu(menu, tr("Abrir monitor del servidor…"), IconFactory.Kind.COMPARE, e -> openServerMonitor());
            case "xevent" -> addMenu(menu, tr("Preparar sesión de eventos…"), IconFactory.Kind.EVENT,
                    e -> insertTemplate(target, "-- Configura aquí filtros y destinos de Extended Events\n"));
            default -> { }
        }
        menu.addSeparator();
        addMenu(menu, tr("Actualizar servidor"), IconFactory.Kind.REFRESH, e -> refreshConnectionObjects(target));
    }

    private static IconFactory.Kind serverCategoryIcon(String key) {
        return switch (key == null ? "" : key.toLowerCase(Locale.ROOT)) {
            case "databases" -> IconFactory.Kind.DATABASE;
            case "programming" -> IconFactory.Kind.SQL;
            case "database_diagrams" -> IconFactory.Kind.COMPARE;
            case "external_resources" -> IconFactory.Kind.FOLDER;
            case "synonyms" -> IconFactory.Kind.SQL;
            case "query_store" -> IconFactory.Kind.HISTORY;
            case "service_broker" -> IconFactory.Kind.CONNECT;
            case "storage" -> IconFactory.Kind.DATABASE;
            case "database_security" -> IconFactory.Kind.KEY;
            case "system_tables", "file_tables", "external_tables", "graph_tables", "ledger_tables" -> IconFactory.Kind.TABLE;
            case "security" -> IconFactory.Kind.KEY;
            case "server_objects" -> IconFactory.Kind.TOOLS;
            case "replication" -> IconFactory.Kind.COMPARE;
            case "always_on" -> IconFactory.Kind.CONNECT;
            case "administration" -> IconFactory.Kind.SETTINGS;
            case "agent" -> IconFactory.Kind.PLAY;
            case "xevent" -> IconFactory.Kind.EVENT;
            default -> IconFactory.Kind.SCHEMA;
        };
    }

    private static IconFactory.Kind serverActionIcon(String key, String name) {
        String text = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (text.contains("usuario") || text.contains("inicio") || text.contains("rol") || text.contains("credencial")) return IconFactory.Kind.USER;
        if (text.contains("auditor") || text.contains("seguridad")) return IconFactory.Kind.KEY;
        if (text.contains("trabaj") || text.contains("alert") || text.contains("operador") || text.contains("proxy")) return IconFactory.Kind.PLAY;
        if (text.contains("evento") || key.equals("xevent")) return IconFactory.Kind.EVENT;
        if (key.equals("replication")) return IconFactory.Kind.COMPARE;
        if (key.equals("server_objects")) return IconFactory.Kind.TOOLS;
        if (key.equals("always_on")) return IconFactory.Kind.CONNECT;
        return IconFactory.Kind.SQL;
    }

    private void openTableDesigner(JdbcSession target, SchemaItem item) {
        if (target == null || !target.isOpen() || !LicenseGate.ensure(this)) return;
        if (target.profile().readOnly()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("La conexión es de solo lectura; no se puede crear una tabla."), tr("Nueva tabla"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        boolean postgres = target.profile().type() == DatabaseType.POSTGRESQL;
        String database = postgres ? item.catalog() : objectNamespace(target, item);
        if (postgres && database != null && !database.isBlank() && !isCurrentPostgresDatabase(target, database)) {
            activateDatabase(target, item);
            return;
        }
        withVisualNamespace(target, database, item.schema(), namespace -> {
            if (postgres) {
                activateSession(target);
                queryPanel.selectDatabase(database);
            } else selectObjectDatabase(target, item);
            var designer = new VisualDatabasePanel(target, namespace.database(), namespace.schema(), true,
                    sql -> openVisualQuery(target, namespace, sql),
                    table -> openTable(target, table, TableWorkbenchPanel.COLUMNS), () -> storedObjectsChanged(target));
            addToolTab(tr("Diseñador de esquemas") + " · " + namespace.label(), designer);
            designer.createTable();
            setStatus(new Object[]{UiLanguage.key("Diseñador de tablas abierto para "), namespace.label()});
        });
    }

    private void openEntityRelationshipDiagram(JdbcSession target, SchemaItem item) {
        if (target == null || !target.isOpen()) return;
        if (target.profile().type() == DatabaseType.POSTGRESQL) {
            String catalog = item == null ? null : item.catalog();
            if (catalog != null && !catalog.isBlank() && !isCurrentPostgresDatabase(target, catalog)) {
                activateDatabase(target, item);
                return;
            }
            withVisualNamespace(target, catalog, item == null ? null : item.schema(), namespace -> {
                activateSession(target);
                queryPanel.selectDatabase(catalog);
                addEntityRelationshipDiagram(target, namespace);
            });
            return;
        }
        String database = item == null ? "" : item.catalog();
        if (database == null || database.isBlank()) database = item == null ? "" : item.schema();
        if (database == null || database.isBlank()) database = queryPanel.activeDatabase();
        if (database == null || database.isBlank()) database = target.profile().database();
        if (database == null || database.isBlank()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Selecciona una base de datos antes de abrir el diagrama entidad-relación."),
                    tr("Diagrama entidad-relación"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String catalog = database;
        String schema = item == null ? null : item.schema();
        withVisualNamespace(target, catalog, schema, namespace -> {
            activateSession(target);
            queryPanel.selectDatabase(catalog);
            addEntityRelationshipDiagram(target, namespace);
        });
    }

    private void addEntityRelationshipDiagram(JdbcSession target, VisualNamespace namespace) {
        VisualDatabasePanel diagram = new VisualDatabasePanel(target, namespace.database(), namespace.schema(), true,
                sql -> openVisualQuery(target, namespace, sql),
                selected -> openTable(target, selected, TableWorkbenchPanel.COLUMNS),
                () -> { if (session == target) refreshObjects(); else refreshConnectionObjects(target); });
        addToolTab(tr("Diagrama ER") + " · " + namespace.label(), diagram);
        SwingUtilities.invokeLater(diagram::generateEntireDiagram);
    }

    private void createDatabase(JdbcSession target) {
        if (target == null || !target.isOpen()) return;
        if (target.profile().readOnly()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("La conexión es de solo lectura; no se puede crear una base de datos."), tr("Nueva base de datos"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        DatabaseType type = target.profile().type();
        if (type == DatabaseType.SQLITE || type == DatabaseType.MONGODB) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Este motor no crea bases de datos con CREATE DATABASE. En SQLite se crea un archivo; en MongoDB la base aparece al crear la primera colección."), tr("Nueva base de datos"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (type == DatabaseType.ORACLE) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Oracle crea bases de datos con herramientas de instancia y privilegios SYSDBA. Usa el editor SQL para ejecutar el procedimiento específico de tu instalación."), tr("Nueva base de datos"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (type == DatabaseType.H2) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),
                    tr("Para crear una base H2, abre Nueva conexión, selecciona H2 e indica un archivo nuevo en la URL JDBC."),
                    tr("Nueva base de datos"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JTextField name = new JTextField(28);
        JPanel form = new JPanel(new BorderLayout(8, 4));
        form.add(new JLabel(tr("Nombre de la nueva base de datos:")), BorderLayout.NORTH);
        form.add(name, BorderLayout.CENTER);
        if (JOptionPane.showConfirmDialog(DialogPosition.owner(this), form, tr("Nueva base de datos"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        String database = name.getText().trim();
        setBusy(true);
        setStatus(tr("Revisando el servidor para crear la base…"));
        new SwingWorker<DatabaseCreationReview, Void>() {
            @Override protected DatabaseCreationReview doInBackground() throws SQLException {
                return DatabaseCreationReview.prepare(target, database);
            }
            @Override protected void done() {
                setBusy(false);
                try {
                    var review = get();
                    if (!isDisplayable()) return;
                    String detail = target.profile().name() + " · " + type.displayName() + "\n"
                            + tr("Servidor") + " · " + review.endpoint() + "\n"
                            + tr("Usuario efectivo") + " · " + review.account() + "\n\n" + review.sql();
                    String confirmation = Confirmations.requestTarget(MainFrame.this, "Nueva base de datos", detail, review.target());
                    if (confirmation == null) setStatus(tr("Operación cancelada."));
                    else executeDatabaseCreation(target, review, confirmation);
                } catch (java.util.concurrent.ExecutionException error) {
                    showError(tr("Nueva base de datos"), error.getCause());
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private void executeDatabaseCreation(JdbcSession target, DatabaseCreationReview review, String confirmation) {
        setBusy(true);
        setStatus(tr("Creando la base de datos…"));
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws SQLException {
                review.execute(confirmation);
                return null;
            }
            @Override protected void done() {
                setBusy(false);
                try {
                    get();
                    refreshConnectionObjects(target);
                    setStatus(new Object[]{UiLanguage.key("Base de datos creada: "), review.target()});
                } catch (java.util.concurrent.ExecutionException error) {
                    showError(tr("No se pudo crear la base de datos"), error.getCause());
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private void bindObjectKey(int key,String name,Runnable action){bindObjectKey(key,0,name,action);}
    private void bindObjectKey(int key,int modifiers,String name,Runnable action){objectTree.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key,modifiers),name);objectTree.getActionMap().put(name,new AbstractAction(){public void actionPerformed(ActionEvent e){action.run();}});}

    private void selectedExplorerAction(String action) {
        Object selected = objectTree.getLastSelectedPathComponent();
        if (!(selected instanceof LazyNode node) || node.nodeSession() == null) return;
        JdbcSession target = node.nodeSession();
        SchemaItem item = node.item();
        DatabaseType type = target.profile().type();
        boolean writable = !target.profile().readOnly();
        if (item.kind() == SchemaItem.Kind.TABLE && type != DatabaseType.MONGODB) {
            switch (action) {
                case "open" -> openTable(target, item, TableWorkbenchPanel.DATA);
                case "open-new" -> openTable(target, item, TableWorkbenchPanel.DATA, true);
                case "indexes" -> openTable(target, item, TableWorkbenchPanel.INDEXES);
                case "relations" -> openTable(target, item, TableWorkbenchPanel.FOREIGN_KEYS);
                case "edit" -> openTable(target, item, TableWorkbenchPanel.COLUMNS);
                case "create" -> { if (writable) openTableDesigner(target, item); }
                case "rename" -> { if (writable) renameTable(target, item); }
                case "drop" -> { if (writable) changeTable(node, TableMaintenance.DROP); }
                case "truncate" -> {
                    if (writable) changeTable(node, TableMaintenance.supportsTruncate(type)
                            ? TableMaintenance.TRUNCATE : TableMaintenance.EMPTY);
                }
                default -> { }
            }
            return;
        }
        if (item.kind() == SchemaItem.Kind.SCHEMA && type != DatabaseType.MONGODB) {
            if (!writable) return;
            if ("create".equals(action)) openTableDesigner(target, item);
            if (!SqlBackupService.supported(type) || !ExplorerSql.userDatabase(objectNamespace(target, item))) return;
            switch (action) {
                case "edit" -> alterDatabase(target, item);
                case "drop" -> dropDatabase(target, item);
                case "truncate" -> prepareDatabaseCleanup(target, item, false);
                default -> { }
            }
            return;
        }
        selectedStoredAction(action);
    }
    private void selectedStoredAction(String action){Object selected=objectTree.getLastSelectedPathComponent();if(!(selected instanceof LazyNode node)||node.nodeSession()==null)return;JdbcSession target=node.nodeSession();SchemaItem item=node.item();var kind=StoredObjectService.objectKind(item.kind());if(kind==null||!StoredObjectService.supported(target.profile().type())||target.profile().readOnly())return;
        switch(action){case "create"->createStoredObject(target,item);case "edit"->{if(item.kind()==kind)editStoredObject(target,item);}case "drop"->{if(item.kind()==kind)dropStoredObject(target,item);}case "rename"->{if(item.kind()==kind&&(kind==SchemaItem.Kind.VIEW||kind==SchemaItem.Kind.EVENT))renameStoredObject(target,item);}}
    }
    private static String storedCaption(SchemaItem.Kind kind,String action){return switch(action){
        case "create"->switch(kind){case VIEW->"Crear vista…";case PROCEDURE->"Crear procedimiento…";case FUNCTION->"Crear función…";case TRIGGER->"Crear trigger…";case EVENT->"Crear evento…";default->"";};
        case "edit"->switch(kind){case VIEW->"Modificar vista…";case PROCEDURE->"Modificar procedimiento…";case FUNCTION->"Modificar función…";case TRIGGER->"Modificar trigger…";case EVENT->"Modificar evento…";default->"";};
        default->switch(kind){case VIEW->"Eliminar vista…";case PROCEDURE->"Eliminar procedimiento…";case FUNCTION->"Eliminar función…";case TRIGGER->"Eliminar trigger…";case EVENT->"Eliminar evento…";default->"";};};}
    private void storedObjectMenu(JPopupMenu menu,LazyNode node){
        SchemaItem item=node.item();JdbcSession target=node.nodeSession();SchemaItem.Kind kind=StoredObjectService.objectKind(item.kind());boolean selected=item.kind()==kind,writable=!target.profile().readOnly()&&target.isOpen();
        objectMenuEntry(menu,storedCaption(kind,"create"),"object-create",IconFactory.Kind.ADD,KeyEvent.VK_F4,writable,()->createStoredObject(target,item));
        objectMenuEntry(menu,storedCaption(kind,"edit"),"object-edit",IconFactory.Kind.EDIT,KeyEvent.VK_F6,writable&&selected,()->editStoredObject(target,item));
        objectMenuEntry(menu,storedCaption(kind,"drop"),"object-drop",IconFactory.Kind.DELETE,KeyEvent.VK_DELETE,writable&&selected,()->dropStoredObject(target,item));
        if(kind==SchemaItem.Kind.VIEW||kind==SchemaItem.Kind.EVENT||kind==SchemaItem.Kind.TRIGGER){menu.addSeparator();var rename=objectMenuEntry(menu,"Renombrar…","object-rename",IconFactory.Kind.EDIT,KeyEvent.VK_F2,writable&&selected&&kind!=SchemaItem.Kind.TRIGGER,()->renameStoredObject(target,item));if(kind==SchemaItem.Kind.TRIGGER)UiLanguage.tooltip(rename,UiLanguage.key("MySQL/MariaDB no permiten renombrar un trigger directamente; modifica su definición y créalo con otro nombre."));}
        menu.addSeparator();objectMenuEntry(menu,"Exportar definición…","object-export",IconFactory.Kind.EXPORT,0,selected,()->exportStoredObject(target,item));objectMenuEntry(menu,"Guardar en proyecto Git…","object-git",IconFactory.Kind.HISTORY,0,selected,()->exportStoredObjectToProject(target,item));
        if (selected && (kind == SchemaItem.Kind.FUNCTION || kind == SchemaItem.Kind.PROCEDURE)) {
            addMenu(menu, "Preparar transferencia de rutina…", IconFactory.Kind.COMPARE,
                    e -> prepareRoutineTransfer(target, item));
        }
        if(kind==SchemaItem.Kind.VIEW){objectMenuEntry(menu,"Ver datos","object-data",IconFactory.Kind.TABLE,0,selected,()->openTable(target,item,TableWorkbenchPanel.DATA));objectMenuEntry(menu,"Exportar datos…","object-export-data",IconFactory.Kind.EXPORT,0,selected,()->exportTable(target,item));}
        if(kind==SchemaItem.Kind.PROCEDURE){
            if(target.profile().type()==DatabaseType.SQLSERVER)objectMenuEntry(menu,"Ejecutar procedimiento…","object-execute",IconFactory.Kind.PLAY,0,selected,()->insertTemplate(target,procedureInvocation(target,item)));
            else objectMenuEntry(menu,"Depurar procedimiento…","object-debug",IconFactory.Kind.PLAY,0,writable&&selected,()->debugStoredProcedure(target,item));
            if(selected)objectMenuEntry(menu,"Preparar ejecución","object-call",IconFactory.Kind.SQL,0,true,()->insertTemplate(target,procedureInvocation(target,item)));
        }
        if(kind==SchemaItem.Kind.FUNCTION&&selected)objectMenuEntry(menu,"Preparar SELECT","object-select",IconFactory.Kind.SQL,0,true,()->insertTemplate(target,functionInvocation(target,item)));
        if(kind==SchemaItem.Kind.PROCEDURE)objectMenuEntry(menu,"Crear ejemplo de depuración…","object-debug-example",IconFactory.Kind.ADD,0,writable,()->{String name="sp_debug_ejemplo_"+Long.toString(System.currentTimeMillis(),36);SchemaItem example=new SchemaItem(SchemaItem.Kind.PROCEDURE,StoredObjectService.namespace(item),null,name,"");var panel=new StoredObjectEditorPanel(target,example,null,this::storedObjectsChanged);panel.setDraft(com.nexodb.debug.DebugExample.sql(StoredObjectService.qualified(example)));addToolTab(tr("Ejemplo de depuración")+" · "+name,panel);});
        menu.addSeparator();objectMenuEntry(menu,"Actualizar","object-refresh",IconFactory.Kind.REFRESH,0,true,()->{if(isGroup(item.kind()))refreshNode(node);else if(node.getParent() instanceof LazyNode parent)refreshNode(parent);});
    }
    private JMenuItem objectMenuEntry(JPopupMenu menu,String caption,String name,IconFactory.Kind icon,int key,boolean enabled,Runnable action){JMenuItem entry=UiLanguage.text(new JMenuItem(tr(caption),IconFactory.of(icon,16)),UiLanguage.key(caption));entry.setName(name);entry.setEnabled(enabled);if(key!=0)entry.setAccelerator(KeyStroke.getKeyStroke(key,0));entry.addActionListener(e->action.run());menu.add(entry);return entry;}
    private void prepareRoutineTransfer(JdbcSession source, SchemaItem item) {
        record Destination(JdbcSession session) {
            @Override public String toString() {
                return session.profile().name() + " · " + session.profile().type().displayName();
            }
        }
        var candidates = sessions.values().stream().filter(JdbcSession::isOpen)
                .filter(target -> !target.profile().readOnly())
                .filter(target -> com.nexodb.db.RoutineTransfer.supported(source.profile().type(),
                        target.profile().type(), item.kind()))
                .map(Destination::new).toList();
        String title = "Preparar transferencia de rutina";
        if (candidates.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Abre una conexión de escritura compatible para preparar la rutina.", title,
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Destination destination = (Destination) JOptionPane.showInputDialog(this, "Conexión de destino", title,
                JOptionPane.PLAIN_MESSAGE, null, candidates.toArray(), candidates.get(0));
        if (destination == null) return;
        JdbcSession target = destination.session();
        boolean mysql = target.profile().type() == DatabaseType.MYSQL || target.profile().type() == DatabaseType.MARIADB;
        String namespace = JOptionPane.showInputDialog(this, mysql ? "Base de destino" : "Esquema de destino",
                mysql ? target.profile().database() : target.profile().type() == DatabaseType.SQLSERVER ? "dbo" : "public");
        if (namespace == null || namespace.isBlank()) return;
        String name = JOptionPane.showInputDialog(this, "Nombre de la rutina en el destino", item.name());
        if (name == null || name.isBlank()) return;
        readStoredObject(source, item, definition -> {
            String sql = com.nexodb.db.RoutineTransfer.draft(source.profile().type(), target.profile().type(), item.kind(),
                    definition.sql(), StoredObjectService.namespace(item), namespace.strip(), name.strip());
            if (!target.isOpen()) throw new IllegalStateException("La conexión de destino se cerró.");
            activateSession(target);
            queryPanel.showActiveQuery();
            if (queryPanel.openScopedQuery(sql, target)) setStatus("Rutina preparada para revisión · " + destination);
        });
    }

    private String procedureInvocation(JdbcSession target,SchemaItem item){return target.profile().type()==DatabaseType.SQLSERVER?"EXEC "+StoredObjectService.qualified(item)+" @p_id = NULL;\n":"CALL "+StoredObjectService.qualified(item)+"();\n";}
    private String functionInvocation(JdbcSession target,SchemaItem item){return target.profile().type()==DatabaseType.SQLSERVER?"SELECT "+StoredObjectService.qualified(item)+"(NULL) AS resultado;\n":"SELECT "+StoredObjectService.qualified(item)+"();\n";}
    private void createStoredObject(JdbcSession target, SchemaItem parent) {
        createStoredObject(target, parent, StoredObjectService.objectKind(parent.kind()), null);
    }

    private void createStoredObject(JdbcSession target, SchemaItem parent, SchemaItem.Kind kind, SchemaItem table) {
        if (target.profile().readOnly() || !LicenseGate.ensure(this)) return;
        String name = JOptionPane.showInputDialog(DialogPosition.owner(this), tr("Nombre del nuevo objeto:"));
        if (name == null) return;
        try {
            boolean sqlServer = target.profile().type() == DatabaseType.SQLSERVER;
            if (sqlServer) StoredObjectService.quoteSqlServer(name);
            else StoredObjectService.quote(name);
            String catalog = objectNamespace(target, parent);
            String schema = sqlServer ? Objects.requireNonNullElse(parent.schema(), "dbo") : null;
            if (sqlServer && schema.isBlank()) schema = "dbo";
            selectObjectDatabase(target, parent);
            SchemaItem item = new SchemaItem(kind, catalog, schema, name, "");
            var panel = new StoredObjectEditorPanel(target, item, null, this::storedObjectsChanged);
            if (table != null) panel.setDraft(StoredObjectService.triggerTemplate(item, table));
            addToolTab(tr("Crear objeto") + " · " + name, panel);
        } catch (Exception error) {
            showError(tr("Crear objeto"), error);
        }
    }
    private void storedObjectsChanged(JdbcSession target){if(target.isOpen()){refreshConnectionObjects(target);if(target==session)queryPanel.refreshCompletions();}}
    private void storedObjectDefinitionChanged(JdbcSession target){if(target.isOpen()&&target==session)queryPanel.refreshCompletions();}
    private void readStoredObject(JdbcSession target,SchemaItem item,java.util.function.Consumer<StoredObjectService.Definition> action){if(!LicenseGate.ensure(this)||!target.isOpen())return;setBusy(true);new SwingWorker<StoredObjectService.Definition,Void>(){protected StoredObjectService.Definition doInBackground()throws Exception{return StoredObjectService.read(target,item);}protected void done(){setBusy(false);try{action.accept(get());}catch(Exception error){showError(tr("No se pudo abrir la definición"),rootCause(error));}}}.execute();}
    private void editStoredObject(JdbcSession target,SchemaItem item){selectObjectDatabase(target,item);String editorName="stored-object-editor:"+StoredObjectFormatStore.key(target.profile(),item);for(int i=0;i<workspaceTabs.getTabCount();i++)if(editorName.equals(workspaceTabs.getComponentAt(i).getName())){workspaceTabs.setSelectedIndex(i);return;}readStoredObject(target,item,definition->addToolTab(tr("Modificar objeto")+" · "+item.name(),new StoredObjectEditorPanel(target,item,definition,this::storedObjectDefinitionChanged)));}
    private void runStoredDdl(JdbcSession target, SchemaItem item, String renameTo) {
        if (!LicenseGate.ensure(this)) return;
        String title = renameTo == null ? "Eliminar objeto…" : "Renombrar objeto…";
        setBusy(true);
        new SwingWorker<StoredObjectWriteReview, Void>() {
            @Override protected StoredObjectWriteReview doInBackground() throws SQLException {
                return renameTo == null ? StoredObjectWriteReview.drop(target, item)
                        : StoredObjectWriteReview.rename(target, item, renameTo);
            }

            @Override protected void done() {
                setBusy(false);
                try {
                    var review = get();
                    String detail = target.profile().name() + " · " + review.target() + "\n\n" + review.preview();
                    String confirmation = Confirmations.requestTarget(MainFrame.this, title, detail, review.target());
                    if (confirmation != null) applyStoredDdl(target, review, confirmation);
                } catch (Exception error) {
                    showError(tr(title), error.getCause() == null ? error : error.getCause());
                }
            }
        }.execute();
    }

    private void applyStoredDdl(JdbcSession target, StoredObjectWriteReview review, String confirmation) {
        setBusy(true);
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws SQLException {
                review.execute(target, confirmation);
                return null;
            }

            @Override protected void done() {
                setBusy(false);
                try {
                    get();
                    storedObjectsChanged(target);
                    setStatus(tr("Objeto actualizado."));
                } catch (Exception error) {
                    showError(tr("No se pudo modificar el objeto"), error.getCause() == null ? error : error.getCause());
                }
            }
        }.execute();
    }

    private void dropStoredObject(JdbcSession target,SchemaItem item){runStoredDdl(target,item,null);}
    private void renameStoredObject(JdbcSession target,SchemaItem item){String name=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nuevo nombre:"),item.name());if(name!=null&&!name.equals(item.name()))runStoredDdl(target,item,name);}
    private void exportStoredObject(JdbcSession target,SchemaItem item){readStoredObject(target,item,definition->{JFileChooser chooser=new JFileChooser();chooser.setSelectedFile(new java.io.File(item.name()+".sql"));if(chooser.showSaveDialog(DialogPosition.owner(this))!=JFileChooser.APPROVE_OPTION)return;Path path=chooser.getSelectedFile().toPath();if(java.nio.file.Files.exists(path)&&!Confirmations.ask(this,"Reemplazar archivo",path.toString()))return;try{java.nio.file.Files.writeString(path,StoredObjectService.exportSql(definition,target.profile().type()));setStatus(tr("Definición exportada: ")+path.getFileName());}catch(Exception error){showError(tr("Exportar definición"),error);}});}
    private void exportStoredObjectToProject(JdbcSession target,SchemaItem item){List<SqlProjectPanel> projects=new ArrayList<>();for(Component component:workspaceTabs.getComponents())if(component instanceof SqlProjectPanel project)projects.add(project);if(projects.isEmpty()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Abre o crea primero un Proyecto SQL desde el menú Archivo."),tr("Guardar en proyecto Git"),JOptionPane.INFORMATION_MESSAGE);return;}record Choice(SqlProjectPanel panel){@Override public String toString(){return panel.projectName()+" · "+panel.root();}}List<Choice> choices=projects.stream().map(Choice::new).toList();Choice selected=(Choice)JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Selecciona el proyecto que conservará la definición y su historial:"),tr("Guardar en proyecto Git"),JOptionPane.PLAIN_MESSAGE,null,choices.toArray(),choices.get(0));if(selected==null)return;readStoredObject(target,item,definition->{String database=safeProjectName(StoredObjectService.namespace(item)),kind=item.kind().name().toLowerCase(Locale.ROOT),name=safeProjectName(item.name());Path relative=Path.of("objetos",database,kind,name+".sql");selected.panel().importSql(relative,StoredObjectService.exportSql(definition,target.profile().type()));workspaceTabs.setSelectedComponent(selected.panel());setStatus(tr("Definición preparada para Git: ")+relative);});}
    private static String safeProjectName(String value){String safe=Objects.toString(value,"objeto").replaceAll("[^A-Za-z0-9._-]+","_");return safe.isBlank()?"objeto":safe;}
    private void debugStoredProcedure(JdbcSession target,SchemaItem item){readStoredObject(target,item,definition->{
        com.nexodb.debug.MysqlProcedure.compile(definition);char[] password=null;
        try{if(secretStore.has(target.profile().id()))password=secretStore.load(target.profile().id());else if(target.profile().authenticationMode()==com.nexodb.model.AuthenticationMode.WINDOWS)password=new char[0];else{JPasswordField field=new JPasswordField(24);if(JOptionPane.showConfirmDialog(DialogPosition.owner(this),new Object[]{tr("Contraseña para dos conexiones independientes de depuración:"),target.profile().name(),field},tr("Depurar procedimiento"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;password=field.getPassword();}addToolTab(tr("Depurar procedimiento")+" · "+item.name(),new StoredProcedureDebugPanel(target.profile(),password,item,definition,this::setStatus));}catch(Exception error){showError(tr("No se pudo iniciar el depurador"),error);}finally{if(password!=null)Arrays.fill(password,'\0');}
    });}

    private JMenuItem addMenu(JPopupMenu menu, String text, IconFactory.Kind icon, ActionListener action) {
        JMenuItem entry = new JMenuItem(text, IconFactory.of(icon, 16));
        entry.addActionListener(action);
        menu.add(entry);
        return entry;
    }

    private JPopupMenu addSubmenu(JPopupMenu menu, String title, IconFactory.Kind icon) {
        JMenu group = UiLanguage.text(new JMenu(tr(title)), UiLanguage.key(title));
        group.setIcon(IconFactory.of(icon, 16));
        menu.add(group);
        return group.getPopupMenu();
    }

    private void tableMenu(JPopupMenu menu, LazyNode node, JdbcSession target, SchemaItem table) {
        DatabaseType type = target.profile().type();
        boolean writable = !target.profile().readOnly();
        boolean mysql = SqlBackupService.supported(type);
        JPopupMenu sql = addSubmenu(menu, "Insertar sentencia SQL", IconFactory.Kind.SQL);
        addMenu(sql, "SELECT", IconFactory.Kind.PLAY, e -> insertSelect(target, table));
        addMenu(sql, "INSERT", IconFactory.Kind.ADD, e -> insertTemplate(target, "INSERT INTO " + qualifiedName(target, table) + " (...)\nVALUES (...);\n"));
        addMenu(sql, "UPDATE", IconFactory.Kind.EDIT, e -> insertTemplate(target, "UPDATE " + qualifiedName(target, table) + "\nSET columna = valor\nWHERE condicion;\n"));
        addMenu(sql, "DELETE", IconFactory.Kind.DELETE, e -> insertTemplate(target, "DELETE FROM " + qualifiedName(target, table) + "\nWHERE condicion;\n"));
        addMenu(menu, tr("Copiar tabla a otra base…"), IconFactory.Kind.COMPARE, e -> copyTable(target, table));
        addMenu(menu, tr("Migrar tablas relacionadas…"), IconFactory.Kind.COPY, e -> migrateRelatedTables(target, table))
                .setEnabled(RelatedTableMigration.supports(target.profile().type()));
        addMenu(menu, tr("Buscar datos…"), IconFactory.Kind.SEARCH, e -> openObjectSearch(target, table));
        menu.addSeparator();
        addMenu(menu, tr("Abrir tabla"), IconFactory.Kind.TABLE, e -> openTable(target, table, TableWorkbenchPanel.DATA))
                .setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F11, 0));
        addMenu(menu, tr("Abrir tabla en una pestaña nueva"), IconFactory.Kind.NEW_TAB, e -> openTable(target, table, TableWorkbenchPanel.DATA, true))
                .setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F11, KeyEvent.CTRL_DOWN_MASK));
        addMenu(menu, tr("Crear tabla…"), IconFactory.Kind.ADD, e -> openTableDesigner(target, table)).setEnabled(writable);
        addMenu(menu, tr("Modificar tabla"), IconFactory.Kind.EDIT, e -> openTable(target, table, TableWorkbenchPanel.COLUMNS))
                .setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F6, 0));
        addMenu(menu, tr("Administrar índices"), IconFactory.Kind.KEY, e -> openTable(target, table, TableWorkbenchPanel.INDEXES))
                .setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F7, 0));
        addMenu(menu, tr("Relaciones / claves foráneas"), IconFactory.Kind.COMPARE, e -> openTable(target, table, TableWorkbenchPanel.FOREIGN_KEYS))
                .setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F10, 0));
        addMenu(menu, tr("Diagrama entidad-relación"), IconFactory.Kind.DIAGRAM, e -> openEntityRelationshipDiagram(target, table));
        JPopupMenu actions = addSubmenu(menu, "Operaciones de tabla", IconFactory.Kind.TOOLS);
        addMenu(actions, tr("Renombrar tabla…"), IconFactory.Kind.EDIT, e -> renameTable(target, table))
                .setEnabled(writable && ExplorerSql.supportsRename(type));
        if (TableMaintenance.supportsTruncate(type)) {
            addMenu(actions, tr("Truncar tabla…"), IconFactory.Kind.DELETE, e -> changeTable(node, TableMaintenance.TRUNCATE))
                    .setEnabled(writable && !tableMaintenanceInProgress.contains(target));
        }
        addMenu(actions, tr("Vaciar tabla…"), IconFactory.Kind.DELETE, e -> changeTable(node, TableMaintenance.EMPTY))
                .setEnabled(writable && !tableMaintenanceInProgress.contains(target));
        addMenu(actions, tr("Eliminar tabla…"), IconFactory.Kind.DELETE, e -> changeTable(node, TableMaintenance.DROP))
                .setEnabled(writable && !tableMaintenanceInProgress.contains(target));
        if (mysql) addMenu(actions, tr("Reordenar columnas"), IconFactory.Kind.COLUMN, e -> openTable(target, table, TableWorkbenchPanel.COLUMNS)).setEnabled(writable);
        addMenu(actions, tr("Duplicar estructura o datos…"), IconFactory.Kind.COPY, e -> duplicateTable(target, table)).setEnabled(writable);
        addMenu(actions, tr("Ver propiedades de la tabla"), IconFactory.Kind.INFO, e -> showTableProperties(target, table));
        addMenu(actions, tr("Ver SQL / DDL"), IconFactory.Kind.SQL, e -> openTable(target, table, TableWorkbenchPanel.DDL));
        if (mysql) addMenu(actions, tr("Cambiar motor de almacenamiento…"), IconFactory.Kind.SETTINGS, e -> changeTableEngine(target, table)).setEnabled(writable);
        objectTransferMenus(menu, target, table);
        if (StoredObjectService.supported(type)) {
            addMenu(menu, tr("Crear trigger…"), IconFactory.Kind.TRIGGER,
                    e -> createStoredObject(target, table, SchemaItem.Kind.TRIGGER, table)).setEnabled(writable);
        }
        menu.addSeparator();
        addMenu(menu, tr("Copiar nombre completo"), IconFactory.Kind.COPY, e -> copyText(qualifiedName(target, table)));
    }

    private void databaseMenu(JPopupMenu menu, JdbcSession target, SchemaItem database) {
        DatabaseType type = target.profile().type();
        boolean mysql = SqlBackupService.supported(type);
        boolean writable = !target.profile().readOnly();
        boolean userDatabase = ExplorerSql.userDatabase(objectNamespace(target, database));
        if (mysql) addMenu(menu, tr("Copiar base a otro servidor o base…"), IconFactory.Kind.COPY, e -> copyDatabase(target, database)).setEnabled(userDatabase);
        addMenu(menu, tr("Copiar tablas a otra base…"), IconFactory.Kind.COMPARE, e -> chooseTableToCopy(target, database));
        if (mysql || type == DatabaseType.SQLSERVER || type == DatabaseType.POSTGRESQL || type == DatabaseType.SNOWFLAKE) {
            addMenu(menu, tr("Crear base de datos…"), IconFactory.Kind.DATABASE, e -> createDatabase(target)).setEnabled(writable);
        }
        if (mysql) addMenu(menu, tr("Modificar base de datos…"), IconFactory.Kind.EDIT, e -> alterDatabase(target, database)).setEnabled(writable && userDatabase);
        addMenu(menu, tr("Buscar datos…"), IconFactory.Kind.SEARCH, e -> openObjectSearch(target, database));
        addMenu(menu, tr("Usar esta base en una consulta"), IconFactory.Kind.DATABASE, e -> activateDatabase(target, database));
        addMenu(menu, tr("Diagrama entidad-relación"), IconFactory.Kind.DIAGRAM, e -> openEntityRelationshipDiagram(target, database));
        JPopupMenu create = addSubmenu(menu, "Crear objeto", IconFactory.Kind.ADD);
        addMenu(create, tr("Tabla…"), IconFactory.Kind.TABLE, e -> openTableDesigner(target, database)).setEnabled(writable);
        if (StoredObjectService.supported(type)) {
            addMenu(create, tr("Vista…"), IconFactory.Kind.VIEW, e -> createStoredObject(target, database, SchemaItem.Kind.VIEW, null)).setEnabled(writable);
            addMenu(create, tr("Procedimiento…"), IconFactory.Kind.PROCEDURE, e -> createStoredObject(target, database, SchemaItem.Kind.PROCEDURE, null)).setEnabled(writable);
            addMenu(create, tr("Función…"), IconFactory.Kind.FUNCTION, e -> createStoredObject(target, database, SchemaItem.Kind.FUNCTION, null)).setEnabled(writable);
            addMenu(create, tr("Trigger…"), IconFactory.Kind.TRIGGER, e -> createStoredObject(target, database, SchemaItem.Kind.TRIGGER, null)).setEnabled(writable);
            if (mysql) addMenu(create, tr("Evento…"), IconFactory.Kind.EVENT, e -> createStoredObject(target, database, SchemaItem.Kind.EVENT, null)).setEnabled(writable);
        }
        if (DatabaseTableMaintenance.supported(type, database)) {
            JPopupMenu operations = addSubmenu(menu, "Operaciones de base de datos", IconFactory.Kind.TOOLS);
            boolean maintenance = writable && !tableMaintenanceInProgress.contains(target);
            addMenu(operations, tr("Vaciar datos de todas las tablas…"), IconFactory.Kind.DELETE,
                    e -> changeDatabaseTables(target, database, TableMaintenance.EMPTY)).setEnabled(maintenance);
            addMenu(operations, tr("Eliminar todas las tablas…"), IconFactory.Kind.DELETE,
                    e -> changeDatabaseTables(target, database, TableMaintenance.DROP)).setEnabled(maintenance);
            if (mysql) {
                operations.addSeparator();
                addMenu(operations, tr("Truncar todas las tablas…"), IconFactory.Kind.DELETE, e -> prepareDatabaseCleanup(target, database, false)).setEnabled(writable && userDatabase);
                addMenu(operations, tr("Vaciar base de datos (todos los objetos)…"), IconFactory.Kind.DELETE, e -> prepareDatabaseCleanup(target, database, true)).setEnabled(writable && userDatabase);
                addMenu(operations, tr("Eliminar base de datos…"), IconFactory.Kind.DELETE, e -> dropDatabase(target, database)).setEnabled(writable && userDatabase);
            }
        }
        objectTransferMenus(menu, target, database);
        addMenu(menu, tr("Exportar esquema a HTML…"), IconFactory.Kind.EXPORT, e -> exportSchemaHtml(target, database));
        addMenu(menu, tr("Actualizar objetos"), IconFactory.Kind.REFRESH, e -> refreshConnectionObjects(target));
    }

    private void objectTransferMenus(JPopupMenu menu, JdbcSession target, SchemaItem item) {
        DatabaseType type = target.profile().type();
        boolean table = item.kind() == SchemaItem.Kind.TABLE;
        boolean mysql = SqlBackupService.supported(type);
        boolean sqlTransfer = mysql || com.nexodb.db.PortableBackupService.supported(type);
        JPopupMenu backup = addSubmenu(menu, "Respaldo y exportación", IconFactory.Kind.BACKUP);
        if (mysql) addMenu(backup, tr("Respaldos programados…"), IconFactory.Kind.EVENT, e -> openObjectBackupTask(target, item));
        addMenu(backup, tr(table ? "Respaldar tabla como SQL…" : "Respaldar base como SQL…"), IconFactory.Kind.BACKUP, e -> transferSql(false, target, item)).setEnabled(sqlTransfer);
        if (table) addMenu(backup, tr("Exportar datos de la tabla…"), IconFactory.Kind.EXPORT, e -> exportTable(target, item));
        JPopupMenu imports = addSubmenu(menu, "Importar", IconFactory.Kind.IMPORT);
        boolean writable = !target.profile().readOnly();
        addMenu(imports, tr("Importar datos externos…"), IconFactory.Kind.IMPORT, e -> importExternal(target, item)).setEnabled(writable && sqlTransfer);
        if (mysql) {
            addMenu(imports, tr("Importar CSV / TSV…"), IconFactory.Kind.TABLE, e -> importTabular(target, item, false)).setEnabled(writable);
            addMenu(imports, tr("Importar XML…"), IconFactory.Kind.SQL, e -> importTabular(target, item, true)).setEnabled(writable);
        }
        addMenu(imports, tr("Ejecutar script SQL…"), IconFactory.Kind.SQL, e -> transferSql(true, target, item)).setEnabled(writable && sqlTransfer);
    }

    private String objectNamespace(JdbcSession target, SchemaItem item) {
        if (item.catalog() != null && !item.catalog().isBlank()) return item.catalog();
        if (item.schema() != null && !item.schema().isBlank()) return item.schema();
        if (item.kind() == SchemaItem.Kind.SCHEMA) return item.name();
        return target.profile().type() == DatabaseType.SQLITE ? "main" : target.profile().database();
    }

    private <T> void runObjectTask(String title, java.util.concurrent.Callable<T> work, java.util.function.Consumer<T> completed) {
        setBusy(true);
        setStatus(tr(title));
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return work.call(); }
            @Override protected void done() {
                setBusy(false);
                try { completed.accept(get()); }
                catch (Exception error) { showError(tr(title), rootCause(error)); }
            }
        }.execute();
    }

    private void openObjectDraft(JdbcSession target, SchemaItem item, String sql) {
        if (!target.isOpen()) return;
        selectObjectDatabase(target, item);
        setWorkspaceVisible(true);
        String context = (target.profile().name() + " · " + objectNamespace(target, item)).replaceAll("[\\r\\n]", " ");
        queryPanel.openScopedQuery("-- " + context + "\n" + sql, target);
    }

    private void openObjectSearch(JdbcSession target, SchemaItem item) {
        if (!LicenseGate.ensure(this) || !target.isOpen()) return;
        String namespace = objectNamespace(target, item);
        if (target.profile().type() == DatabaseType.POSTGRESQL && !isCurrentPostgresDatabase(target, namespace)) {
            activateDatabase(target, item);
            return;
        }
        String table = item.kind() == SchemaItem.Kind.TABLE ? item.name() : "";
        openDataSearch(target, namespace, item.schema(), table);
    }

    private void openDataSearch(JdbcSession target, String database, String schema, String table) {
        withVisualNamespace(target, database, schema, namespace ->
                addToolTab(tr("Buscar datos") + " · " + (table.isBlank() ? namespace.label() : table),
                        new DataSearchPanel(target, namespace.database(), namespace.schema(), table, sql -> {
                            if (!target.isOpen()) return;
                            activateSession(target);
                            String required = namespace.requiredCatalog();
                            if (required == null && SchemaMetadataReader.catalogNamespace(target.profile().type())) {
                                required = namespace.database();
                            }
                            if (required != null) queryPanel.selectDatabase(required);
                            if (queryPanel.openScopedQuery(sql, target, required)) queryPanel.executeCurrent();
                        })));
    }

    private void openObjectBackupTask(JdbcSession target, SchemaItem item) {
        var panel = new ScheduledTasksPanel(scheduledTasks, profileStore::load, target.profile().id(),
                objectNamespace(target, item), sessions::get);
        addToolTab(tr("Tareas programadas"), panel);
        panel.create(com.nexodb.db.ScheduledTasks.Kind.BACKUP);
    }

    private void renameTable(JdbcSession target, SchemaItem table) {
        if (!LicenseGate.ensure(this) || target.profile().readOnly()
                || !ExplorerSql.supportsRename(target.profile().type())) return;
        String name = JOptionPane.showInputDialog(DialogPosition.owner(this), tr("Nuevo nombre de la tabla:"), table.name());
        if (name == null || name.isBlank() || name.equals(table.name())) return;
        try {
            openObjectDraft(target, table, ExplorerSql.renameTable(target.profile().type(), table, name));
        } catch (IllegalArgumentException error) {
            showError(tr("Renombrar tabla…"), error);
        }
    }

    private void duplicateTable(JdbcSession source, SchemaItem table) {
        if (!source.isOpen() || source.profile().readOnly()) return;
        new TableCopyDialog(this, source, table, List.of(source), () -> refreshConnectionObjects(source), true).showDialog();
    }

    private void showTableProperties(JdbcSession target, SchemaItem table) {
        runObjectTask("Leyendo propiedades de la tabla…", () -> {
            var text = new StringBuilder(target.profile().name()).append(" · ").append(table.qualifiedName());
            try (JdbcSession.ReadLease lease = target.borrowReadOnly()) {
                var metadata = lease.session().connection().getMetaData();
                String pattern = table.name();
                String escape = metadata.getSearchStringEscape();
                if (escape != null && !escape.isBlank()) pattern = pattern.replace(escape, escape + escape).replace("%", escape + "%").replace("_", escape + "_");
                try (var rows = metadata.getTables(table.catalog(), table.schema(), pattern, null)) {
                    while (rows.next()) {
                        if (!table.name().equals(rows.getString("TABLE_NAME"))) continue;
                        text.append("\n").append(tr("Tipo")).append(" · ").append(rows.getString("TABLE_TYPE"));
                        String comment = rows.getString("REMARKS");
                        if (comment != null && !comment.isBlank()) text.append("\n").append(tr("Comentario")).append(" · ").append(comment);
                        break;
                    }
                }
                if (SqlBackupService.supported(target.profile().type())) {
                    try (var query = lease.session().connection().prepareStatement(
                            "SELECT ENGINE,TABLE_COLLATION,ROW_FORMAT FROM information_schema.TABLES WHERE TABLE_SCHEMA=? AND TABLE_NAME=?")) {
                        query.setString(1, objectNamespace(target, table));
                        query.setString(2, table.name());
                        try (var rows = query.executeQuery()) {
                            if (rows.next()) {
                                text.append("\n").append(tr("Motor")).append(" · ").append(rows.getString(1));
                                text.append("\n").append(tr("Intercalación")).append(" · ").append(rows.getString(2));
                                text.append("\n").append(tr("Formato de fila")).append(" · ").append(rows.getString(3));
                            }
                        }
                    }
                }
            }
            return text.toString();
        }, text -> {
            JTextArea details = new JTextArea(text, 7, 54);
            details.setEditable(false);
            JOptionPane.showMessageDialog(DialogPosition.owner(this), new JScrollPane(details),
                    tr("Propiedades de la tabla"), JOptionPane.INFORMATION_MESSAGE);
        });
    }

    private void changeTableEngine(JdbcSession target, SchemaItem table) {
        runObjectTask("Leyendo motores de almacenamiento…", () -> {
            List<String> engines = new ArrayList<>();
            try (JdbcSession.ReadLease lease = target.borrowReadOnly();
                 Statement statement = lease.session().connection().createStatement();
                 ResultSet rows = statement.executeQuery("SHOW ENGINES")) {
                while (rows.next()) {
                    String support = rows.getString("Support");
                    String engine = rows.getString("Engine");
                    if (engine != null && engine.matches("[A-Za-z0-9_]+") && ("YES".equalsIgnoreCase(support)
                            || "DEFAULT".equalsIgnoreCase(support))) engines.add(engine);
                }
            }
            return engines;
        }, engines -> {
            if (engines.isEmpty()) {
                setStatus(tr("El servidor no informó motores habilitados."));
                return;
            }
            Object engine = JOptionPane.showInputDialog(DialogPosition.owner(this), tr("Motor de almacenamiento de destino"),
                    tr("Cambiar motor de almacenamiento…"), JOptionPane.PLAIN_MESSAGE, null, engines.toArray(), engines.get(0));
            if (engine != null) openObjectDraft(target, table,
                    "ALTER TABLE " + SqlBackupService.quote(objectNamespace(target, table)) + "." + SqlBackupService.quote(table.name())
                            + " ENGINE = " + engine + ";");
        });
    }

    private void alterDatabase(JdbcSession target, SchemaItem database) {
        String name = objectNamespace(target, database);
        if (!ExplorerSql.userDatabase(name)) return;
        runObjectTask("Leyendo intercalaciones disponibles…", () -> {
            Map<String, String> collations = new LinkedHashMap<>();
            try (JdbcSession.ReadLease lease = target.borrowReadOnly();
                 Statement statement = lease.session().connection().createStatement();
                 ResultSet rows = statement.executeQuery("SHOW COLLATION")) {
                while (rows.next()) {
                    String collation = rows.getString("Collation"), charset = rows.getString("Charset");
                    if (collation != null && charset != null && collation.matches("[A-Za-z0-9_]+")
                            && charset.matches("[A-Za-z0-9_]+")) collations.put(collation, charset);
                }
            }
            return collations;
        }, collations -> {
            if (collations.isEmpty()) {
                setStatus(tr("El servidor no informó intercalaciones disponibles."));
                return;
            }
            JComboBox<String> choice = new JComboBox<>(collations.keySet().stream().sorted().toArray(String[]::new));
            if (JOptionPane.showConfirmDialog(DialogPosition.owner(this), new Object[]{name, tr("Intercalación de destino"), choice},
                    tr("Modificar base de datos…"), JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
            String collation = (String) choice.getSelectedItem();
            openObjectDraft(target, database, "ALTER DATABASE " + SqlBackupService.quote(name)
                    + " CHARACTER SET " + collations.get(collation) + " COLLATE " + collation + ";");
        });
    }

    private void dropDatabase(JdbcSession target, SchemaItem database) {
        String name = objectNamespace(target, database);
        if (!target.profile().readOnly() && ExplorerSql.userDatabase(name)) {
            openObjectDraft(target, database, "-- " + tr("Elimina la base de datos y todos sus objetos.") + "\nDROP DATABASE "
                    + SqlBackupService.quote(name) + ";");
        }
    }

    private void changeDatabaseTables(JdbcSession target, SchemaItem database, TableMaintenance action) {
        if (tableMaintenanceInProgress.contains(target) || !LicenseGate.ensure(this)) return;
        if (target.profile().type() == DatabaseType.POSTGRESQL && !isCurrentPostgresDatabase(target, database.name())) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),
                    tr("Usa «Usar esta base en una consulta» para abrir la base PostgreSQL antes de continuar."));
            return;
        }
        tableMaintenanceInProgress.add(target);
        boolean dropping = action == TableMaintenance.DROP;
        String title = dropping ? "Eliminar todas las tablas…" : "Vaciar datos de todas las tablas…";
        runTableMaintenance(target, title, true,
                control -> DatabaseTableMaintenance.prepare(target, database, action, control), review -> {
                    var plan = review.plan();
                    if (plan.tables().isEmpty() || !target.isOpen()) {
                        setStatus(tr(target.isOpen() ? "La selección no contiene tablas de usuario." : "La conexión está cerrada."));
                        return;
                    }
                    String message = target.profile().name() + " · " + review.target() + "\n"
                            + tr(dropping ? "Se eliminarán las tablas y sus datos." : "Se borrarán todas las filas y se conservará la estructura.")
                            + "\n" + tr("Tablas afectadas") + " · " + plan.tables().size()
                            + (plan.transactional() ? "" : "\n" + tr("Si falla una sentencia, los cambios previos pueden quedar aplicados."))
                            + "\n\n" + String.join("\n", plan.tables());
                    String confirmation = Confirmations.requestTarget(MainFrame.this, title, message, review.target());
                    if (confirmation != null) {
                        executeDatabaseTableChange(target, review, title, confirmation);
                    } else {
                        setStatus(tr("Operación cancelada."));
                    }
                }, () -> {}, ignored -> {});
    }

    private void executeDatabaseTableChange(JdbcSession target, DatabaseTableMaintenance.Review review,
                                            String title, String confirmation) {
        var plan = review.plan();
        boolean dropping = plan.action() == TableMaintenance.DROP;
        setWorkspaceVisible(true);
        queryPanel.showActiveQuery();
        var messages = queryPanel.maintenanceMessages(tr(title), target.profile().name() + " · " + review.target());
        tableMaintenanceInProgress.add(target);
        runTableMaintenance(target, title, false, control -> {
                    DatabaseTableMaintenance.execute(target, review, confirmation, control);
                    return null;
                }, ignored -> {
                    if (!dropping) {
                        for (Component tab : workspaceTabs.getComponents()) {
                            if (tab instanceof TableWorkbenchPanel panel && panel.session() == target
                                    && plan.tables().contains(panel.item().qualifiedName())) panel.refresh();
                        }
                    }
                    setStatus(tr(dropping ? "Tablas eliminadas" : "Tablas vaciadas") + " · " + plan.tables().size());
                }, () -> {
                    if (dropping) storedObjectsChanged(target);
                }, messages);
    }

    @FunctionalInterface
    private interface TableMaintenanceWork<T> {
        T run(DatabaseTableMaintenance.Control control) throws SQLException;
    }

    private <T> void runTableMaintenance(JdbcSession target, String title, boolean review,
                                        TableMaintenanceWork<T> work, java.util.function.Consumer<T> success, Runnable cleanup,
                                        java.util.function.Consumer<String> messages) {
        setBusy(true);
        setStatus(tr(review ? "Revisando tablas y dependencias…" : "Comprobando la revisión antes de aplicar los cambios…"));
        record Notice(boolean progress, String text) {}
        final class Worker extends SwingWorker<T, Notice> {
            private final DatabaseTableMaintenance.Control control = new DatabaseTableMaintenance.Control(this::report,
                    message -> publish(new Notice(false, message)));
            private final BackgroundOperations.Operation operation = BackgroundOperations.create(BackgroundOperations.Kind.MIGRATION,
                    tr(title), target.profile().name(), () -> {
                        control.cancel();
                        SwingUtilities.invokeLater(() -> {
                            if (!isDone()) setStatus(tr(review ? "Deteniendo la revisión…" : "Deteniendo el mantenimiento tras la sentencia actual…"));
                        });
                    }, null, review ? BackgroundOperations.timeoutSeconds() : 0);

            private void stoppedReview() {
                setStatus(tr(operation.snapshot().timedOut()
                        ? "Se agotó el tiempo de revisión. No se modificaron tablas."
                        : "Revisión detenida. No se modificaron tablas."));
            }

            private void report(int percent, String detail) {
                operation.progress(percent, detail);
                publish(new Notice(true, detail));
            }

            @Override protected T doInBackground() throws Exception {
                operation.awaitTurn();
                return work.run(control);
            }

            @Override protected void process(List<Notice> notices) {
                String lastProgress = null;
                for (Notice notice : notices) {
                    if (notice.progress()) lastProgress = notice.text();
                    else messages.accept(notice.text());
                }
                if (lastProgress != null && operation.snapshot().active()) setStatus(lastProgress);
            }

            @Override protected void done() {
                setBusy(false);
                if (review) tableMaintenanceInProgress.remove(target);
                try {
                    T result = get();
                    if (review && !operation.snapshot().active()) {
                        stoppedReview();
                        return;
                    }
                    operation.complete(tr(review ? "Revisión terminada" : "Operación terminada"));
                    if (!review) messages.accept(tr("Operación terminada."));
                    success.accept(result);
                } catch (Exception failure) {
                    if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                    Throwable cause = failure instanceof java.util.concurrent.ExecutionException && failure.getCause() != null
                            ? failure.getCause() : failure;
                    var state = operation.snapshot().state();
                    operation.fail(cause);
                    if (!review) messages.accept(Objects.toString(cause.getMessage(), tr("Operación detenida.")));
                    if (review && (state == BackgroundOperations.State.CANCELLED || state == BackgroundOperations.State.TIMED_OUT)) {
                        stoppedReview();
                    } else if (!review && state == BackgroundOperations.State.CANCELLED
                            && cause instanceof SQLException sql && "57014".equals(sql.getSQLState())) {
                        setStatus(tr("Operación cancelada. Revisa Mensajes para ver los cambios confirmados."));
                    } else if (cause instanceof java.util.concurrent.CancellationException
                            || (cause.getClass() == SQLException.class && "57014".equals(((SQLException) cause).getSQLState()))) {
                        setStatus(tr("Operación cancelada."));
                    } else {
                        setStatus(tr("El mantenimiento de tablas se detuvo."));
                        showError(tr(title), cause);
                    }
                } finally {
                    if (!review) tableMaintenanceInProgress.remove(target);
                    cleanup.run();
                }
            }
        }
        new Worker().execute();
    }

    private void prepareDatabaseCleanup(JdbcSession target, SchemaItem database, boolean dropObjects) {
        String name = objectNamespace(target, database);
        if (target.profile().readOnly() || !ExplorerSql.userDatabase(name)) return;
        runObjectTask("Leyendo objetos de la base…", () -> {
            try (JdbcSession.ReadLease lease = target.borrowReadOnly()) {
                return ExplorerSql.databaseOperations(name, SqlBackupService.objects(lease.session().connection(), name), dropObjects);
            }
        }, script -> {
            if (script.isBlank()) {
                setStatus(tr("La base no contiene objetos para esta operación."));
                return;
            }
            openObjectDraft(target, database, "-- "
                    + tr("Revisa el orden de las dependencias. Si una sentencia falla, los cambios anteriores pueden permanecer.")
                    + "\n" + script + "\n");
        });
    }

    private void exportSchemaHtml(JdbcSession target, SchemaItem database) {
        if (!LicenseGate.ensure(this)) return;
        String name = objectNamespace(target, database);
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new java.io.File(safeProjectName(name) + "-esquema.html"));
        if (chooser.showSaveDialog(DialogPosition.owner(this)) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        if (Files.exists(file) && !Confirmations.ask(this, "Reemplazar archivo", file.toString())) return;
        runObjectTask("Exportando el esquema…", () -> {
            try (JdbcSession.ReadLease lease = target.borrowReadOnly()) {
                var dictionary = com.nexodb.db.DataDictionaryService.complete(lease.session(), name, null);
                Files.writeString(file, com.nexodb.db.DataDictionaryService.html(dictionary));
            }
            return file;
        }, saved -> setStatus(tr("Esquema HTML guardado") + " · " + saved));
    }

    private void copyDatabase(JdbcSession source, SchemaItem database) {
        String name = objectNamespace(source, database);
        if (!LicenseGate.ensure(this) || !ExplorerSql.userDatabase(name)) return;
        record Destination(JdbcSession session) {
            @Override public String toString() {
                var profile = session.profile();
                return profile.name() + " · " + profile.host() + ":" + profile.port();
            }
        }
        var destinations = sessions.values().stream()
                .filter(open -> SqlBackupService.supported(open.profile().type()) && !open.profile().readOnly())
                .map(Destination::new).toArray(Destination[]::new);
        if (destinations.length == 0) {
            setStatus(tr("Abre una conexión MySQL o MariaDB con permiso de escritura."));
            return;
        }
        JComboBox<Destination> connection = new JComboBox<>(destinations);
        JTextField destinationName = new JTextField(name.substring(0, Math.min(60, name.length())) + "_copia", 24);
        String title = "Copiar base a otro servidor o base…";
        while (JOptionPane.showConfirmDialog(DialogPosition.owner(this), new Object[]{
                source.profile().name() + " · " + name, tr("Conexión de destino"), connection,
                tr("Nombre de la nueva base"), destinationName
        }, tr(title), JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            Destination destination = (Destination) connection.getSelectedItem();
            String selected = destinationName.getText().strip();
            if (destination == null || !ExplorerSql.userDatabase(selected) || selected.length() > 64) {
                JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Escribe un nombre válido para una nueva base."), tr(title), JOptionPane.WARNING_MESSAGE);
                continue;
            }
            String details = source.profile().name() + " · " + name + " → " + destination + " · " + selected
                    + "\n\n" + tr("La copia requiere una base nueva. Los eventos copiados quedarán deshabilitados.")
                    + "\n" + tr("Si la restauración falla, pueden quedar objetos en la base de destino.");
            if (!Confirmations.ask(this, title, details)) return;
            runObjectTask("Copiando base de datos…",
                    () -> com.nexodb.db.DatabaseCopyService.copy(source, name, destination.session(), selected,
                            status -> SwingUtilities.invokeLater(() -> setStatus(status))),
                    report -> {
                        refreshConnectionObjects(destination.session());
                        setStatus(tr("Base copiada") + " · " + selected + " · " + report.objects() + " " + tr("objetos"));
                    });
            return;
        }
    }

    private void importExternal(JdbcSession target, SchemaItem item) {
        if (!SqlBackupService.supported(target.profile().type())) {
            transferSql(true, target, item);
            return;
        }
        Object[] options = {tr("Archivo CSV / TSV"), tr("Archivo XML"), tr("Archivo SQL")};
        int selected = JOptionPane.showOptionDialog(DialogPosition.owner(this), tr("Origen de los datos:"),
                tr("Importar datos externos"), JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (selected == 2) transferSql(true, target, item);
        else if (selected >= 0) importTabular(target, item, selected == 1);
    }

    private void importTabular(JdbcSession target, SchemaItem item, boolean xml) {
        if (!target.isOpen() || target.profile().readOnly() || !LicenseGate.ensure(this)) return;
        String table = item.kind() == SchemaItem.Kind.TABLE ? item.name() : "";
        new CsvImportDialog(this, target, objectNamespace(target, item), table, xml).setVisible(true);
    }

    private void changeTable(LazyNode node, TableMaintenance action) {
        JdbcSession target = node.nodeSession();
        if (target == null || tableMaintenanceInProgress.contains(target) || !LicenseGate.ensure(this)) return;
        SchemaItem table = node.item();
        String title = switch (action) {
            case DROP -> "Eliminar tabla…";
            case TRUNCATE -> "Truncar tabla…";
            case EMPTY -> "Vaciar tabla…";
        };
        tableMaintenanceInProgress.add(target);
        setBusy(true);
        new SwingWorker<DatabaseTableMaintenance.Review, Void>() {
            @Override protected DatabaseTableMaintenance.Review doInBackground() throws SQLException {
                return DatabaseTableMaintenance.prepare(target, table, action);
            }

            @Override protected void done() {
                setBusy(false);
                try {
                    confirmTableChange(node, target, title, get());
                } catch (Exception error) {
                    tableMaintenanceInProgress.remove(target);
                    showError(tr(title), rootCause(error));
                }
            }
        }.execute();
    }

    private void confirmTableChange(LazyNode node, JdbcSession target, String title, DatabaseTableMaintenance.Review review) {
        var plan = review.plan();
        TableMaintenance action = plan.action();
        SchemaItem table = plan.scope();
        TableMaintenance.Command command = plan.commands().get(0);
        boolean dropping = action == TableMaintenance.DROP;
        String effect = switch (action) {
            case DROP -> tr("Se eliminarán la estructura de la tabla y todos sus datos.");
            case TRUNCATE -> tr("Se borrarán todas las filas con TRUNCATE. El motor puede reiniciar los contadores de identidad.");
            case EMPTY -> tr("Se borrarán todas las filas. Se conservará la estructura de la tabla.");
        };
        String context = target.profile().name();
        if (command.database() != null && !command.database().isBlank()) context += " · " + command.database();
        if (command.scope() != null && !command.scope().schema().isBlank()) context += " · " + command.scope().schema();
        String detail = context + "\n\n" + command.sql() + ";\n\n" + effect
                + "\n" + tr("Se aplican las reglas de la base de datos para claves foráneas y disparadores.")
                + "\n" + tr("La operación se confirma de inmediato. ¿Continuar?");
        String confirmation = Confirmations.requestTarget(this, title, detail, review.target());
        if (confirmation == null) {
            tableMaintenanceInProgress.remove(target);
            return;
        }

        setStatus(dropping ? tr("Eliminando tabla…") : tr("Vaciando tabla…"));
        setBusy(true);
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws SQLException {
                DatabaseTableMaintenance.execute(target, review, confirmation);
                return null;
            }

            @Override protected void done() {
                tableMaintenanceInProgress.remove(target);
                setBusy(false);
                try {
                    get();
                } catch (Exception error) {
                    setStatus(dropping ? tr("No se pudo eliminar la tabla.") : tr("No se pudo vaciar la tabla."));
                    showError(tr(title), rootCause(error));
                    return;
                }
                if (dropping) {
                    if (node.getRoot() == objectRoot && node.getParent() != null) objectModel.removeNodeFromParent(node);
                    else if (sessions.get(target.profile().id()) == target) refreshConnectionObjects(target);
                    if (queryPanel.currentSession() == target) queryPanel.refreshCompletions();
                } else {
                    for (Component tab : workspaceTabs.getComponents()) {
                        if (tab instanceof TableWorkbenchPanel panel && panel.session() == target && panel.item().equals(table)) {
                            panel.refresh();
                        }
                    }
                }
                setStatus(new Object[]{UiLanguage.key(dropping ? "Tabla eliminada" : "Tabla vaciada"), " · ", table.qualifiedName()});
            }
        }.execute();
    }

    private void copyTable(JdbcSession source, SchemaItem table) {
        if (source == null || !source.isOpen()) return;
        new TableCopyDialog(this, source, table, new ArrayList<>(sessions.values()), () -> {
            for (JdbcSession open : new ArrayList<>(sessions.values())) if (open.isOpen()) refreshConnectionObjects(open);
        }).showDialog();
    }

    private void migrateRelatedTables(JdbcSession source, SchemaItem table) {
        if (source == null || !source.isOpen()) return;
        new TableCopyDialog(this, source, table, new ArrayList<>(sessions.values()), () -> {
            for (JdbcSession open : new ArrayList<>(sessions.values())) if (open.isOpen()) refreshConnectionObjects(open);
        }, false, true).showDialog();
    }

    private void chooseTableToCopy(JdbcSession source, SchemaItem schema) {
        if (source == null || !source.isOpen()) return;
        setBusy(true);
        setStatus(new Object[]{UiLanguage.key("Cargando tablas de "), schema.name(), "…"});
        new SwingWorker<List<SchemaItem>, Void>() {
            @Override protected List<SchemaItem> doInBackground() throws Exception {
                return loadTables(source, schema, "TABLE", SchemaItem.Kind.TABLE);
            }
            @Override protected void done() {
                setBusy(false);
                try {
                    List<SchemaItem> tables = get();
                    if (tables.isEmpty()) {
                        JOptionPane.showMessageDialog(DialogPosition.owner(MainFrame.this), tr("La base no contiene tablas."), tr("Copiar tabla"), JOptionPane.INFORMATION_MESSAGE);
                        return;
                    }
                    if (!com.nexodb.db.RelatedTableMigration.supports(source.profile().type())) {
                        SchemaItem selected = (SchemaItem) JOptionPane.showInputDialog(DialogPosition.owner(MainFrame.this),
                                tr("Selecciona la tabla que deseas copiar:"), tr("Copiar tabla a otra base"),
                                JOptionPane.PLAIN_MESSAGE, IconFactory.of(IconFactory.Kind.TABLE, 28), tables.toArray(), tables.get(0));
                        if (selected != null) copyTable(source, selected);
                        return;
                    }
                    var options = new ArrayList<ComparisonObjectChooser.Item>();
                    for (int i = 0; i < tables.size(); i++)
                        options.add(new ComparisonObjectChooser.Item(Integer.toString(i), tables.get(i).qualifiedName()));
                    ComparisonObjectChooser.chooseForCopy(MainFrame.this, options).ifPresent(keys -> {
                        var selection = new ArrayList<SchemaItem>();
                        for (int i = 0; i < tables.size(); i++)
                            if (keys.contains(Integer.toString(i))) selection.add(tables.get(i));
                        new TableCopyDialog(MainFrame.this, source, selection, new ArrayList<>(sessions.values()), () -> {
                            for (JdbcSession open : new ArrayList<>(sessions.values())) if (open.isOpen()) refreshConnectionObjects(open);
                        }).showDialog();
                    });
                } catch (Exception error) {
                    showError(tr("No se pudieron cargar las tablas"), rootCause(error));
                }
            }
        }.execute();
    }

    private void exportTable(JdbcSession target, SchemaItem table) {
        if (target == null || !target.isOpen()) return;
        JSpinner limit = new JSpinner(new SpinnerNumberModel(0, 0, Integer.MAX_VALUE, 1000));
        JPanel options = new JPanel(new BorderLayout(8, 8));
        options.add(UiLanguage.text(new JLabel(tr("Máximo de filas (0 = todas):")), UiLanguage.key("Máximo de filas (0 = todas):")), BorderLayout.NORTH);
        options.add(limit, BorderLayout.CENTER);
        if (JOptionPane.showConfirmDialog(DialogPosition.owner(this), options, tr("Exportar ") + table.name(),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        ExportChooser.Request request = ExportChooser.choose(this, table.name());
        if (request == null) return;
        long maxRows = ((Number) limit.getValue()).longValue();
        String qualified = qualifiedName(target, table);
        setBusy(true);
        setStatus(new Object[]{UiLanguage.key("Exportando "), table.name(), "…"});
        new SwingWorker<Long, Long>() {
            @Override protected Long doInBackground() throws Exception {
                return DataExporter.writeStreaming(request.path(),request.format(),qualified,writer->target.streamResult("SELECT * FROM "+qualified,List.of(),maxRows==0?Long.MAX_VALUE:maxRows,new JdbcSession.ResultStream(){
                    public void start(List<String> columns,List<Integer> types)throws Exception{writer.start(columns);}
                    public void row(List<Object> values)throws Exception{writer.row(values);}
                },rows->{if(!isCancelled())publish(rows);}));
            }
            @Override protected void process(List<Long> values){if(!values.isEmpty())setStatus(new Object[]{UiLanguage.key("Exportando "),table.name(),UiLanguage.key(" · "),values.get(values.size()-1),UiLanguage.key(" filas…")});}
            @Override protected void done() {
                setBusy(false);
                try {
                    long rows = get();
                    setStatus(new Object[]{(request.format()), UiLanguage.key(" exportado · "), rows, UiLanguage.key(" filas · "), request.path().getFileName()});
                } catch (Exception error) {
                    showError(tr("No se pudo exportar la tabla"), rootCause(error));
                }
            }
        }.execute();
    }

    private TableWorkbenchPanel openTable(JdbcSession target, SchemaItem item, int section) {
        return openTable(target, item, section, false);
    }

    private TableWorkbenchPanel openTable(JdbcSession target, SchemaItem item, int section, boolean newTab) {
        if (target == null || !target.isOpen()) return null;
        selectObjectDatabase(target,item);
        for (int i = 0; i < workspaceTabs.getTabCount(); i++) {
            Component component = workspaceTabs.getComponentAt(i);
            if (!newTab && component instanceof TableWorkbenchPanel panel && panel.session() == target && panel.item().equals(item)) {
                panel.selectSection(section);
                workspaceTabs.setSelectedIndex(i);
                return panel;
            }
        }
        TableWorkbenchPanel panel = new TableWorkbenchPanel(target, item, qualifiedName(target, item), this::setStatus, section);
        UiDesign.enhance(panel);
        panel.setStructureChanged(queryPanel::refreshCompletions);
        String tabTitle = target.profile().name() + " · " + item.name();
        workspaceTabs.addTab(tabTitle, IconFactory.of(item.kind() == SchemaItem.Kind.VIEW ? IconFactory.Kind.VIEW : IconFactory.Kind.TABLE, 16), panel);
        int index = workspaceTabs.indexOfComponent(panel);
        workspaceTabs.setTabComponentAt(index, closableTab(tabTitle, panel));
        workspaceTabs.setSelectedComponent(panel);
        return panel;
    }

    private Component closableTab(String title, Component component) {
        JPanel tab = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        tab.setOpaque(false);
        int index = workspaceTabs.indexOfComponent(component);
        tab.add(new JLabel(title, workspaceTabs.getIconAt(index), JLabel.LEADING));
        JButton close = UiDesign.tabClose("Cerrar pestaña");
        close.addActionListener(e -> {if(component instanceof TableWorkbenchPanel table&&!table.canClose())return;if(component instanceof SqlProjectPanel project&&!project.canClose())return;if(component instanceof StoredObjectEditorPanel editor&&!editor.canClose())return;if(component instanceof StoredProcedureDebugPanel debug){if(!debug.canClose())return;debug.dispose();}if(component instanceof ExecutionPlanPanel plan&&!plan.canClose())return;if(component instanceof AiAssistantPanel ai)ai.dispose();if(component instanceof VisualDatabasePanel visual)visual.disposePanel();if(component instanceof DatabaseDevOpsPanel devOps)devOps.disposePanel();if(component instanceof DataQualityPanel quality)quality.disposePanel();if(component instanceof DataSearchPanel search)search.disposePanel();if(component instanceof DataDictionaryPanel dictionary)dictionary.disposePanel();if(component instanceof DataLineagePanel lineage)lineage.disposePanel();if(component instanceof MigrationPanel migrations)migrations.disposePanel();if(component instanceof BackgroundOperationsPanel operations)operations.disposePanel();if(component instanceof ServerMonitorPanel monitor)monitor.disposePanel();if(component instanceof EngineAdministrationPanel engine)engine.disposePanel();if(component instanceof PostgresLockMonitorPanel locks)locks.disposePanel();if(component instanceof AuditPanel audit)audit.disposePanel();if(component instanceof com.nexodb.reporting.ui.ReportDesignerPanel report){if(!report.canClose())return;report.dispose();}workspaceTabs.remove(component);});
        tab.add(close);
        return tab;
    }

    private void insertSelect(JdbcSession target, SchemaItem item) {
        insertTemplate(target, "SELECT *\nFROM " + qualifiedName(target, item) + ";\n");
    }

    private void openLargeSqlFile(SqlFiles.Large file) {
        for (Component component : workspaceTabs.getComponents()) {
            if (component instanceof LargeSqlFilePanel panel && panel.file().equals(file)) {
                workspaceTabs.setSelectedComponent(panel);
                return;
            }
        }
        var panel = new LargeSqlFilePanel(file, path -> transferSql(true, session, null, path));
        addToolTab(file.path().getFileName().toString(), panel);
    }

    private void transferSql(boolean importing,JdbcSession target,SchemaItem item){
        transferSql(importing, target, item, null);
    }

    private void transferSql(boolean importing, JdbcSession target, SchemaItem item, Path sourceFile) {
        if(target==null||!target.isOpen()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Conecta primero una base de datos."));return;}
        ConnectionProfile profile=target.profile();
        if(!com.nexodb.db.SqlBackupService.supported(profile.type())&&!com.nexodb.db.PortableBackupService.supported(profile.type())){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Este motor todavía no admite respaldo o restauración SQL desde AdisDB."));return;}
        if(importing&&profile.readOnly()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Esta conexión es de solo lectura. Edita la conexión y desactiva Solo lectura antes de importar SQL."));return;}
        char[] password=null;
        try{
            if(profile.type()==DatabaseType.H2)password=new char[0];
            else if(secretStore.has(profile.id()))password=secretStore.load(profile.id());
            else if(profile.authenticationMode()==com.nexodb.model.AuthenticationMode.WINDOWS)password=new char[0];
            else{JPasswordField field=new JPasswordField(24);if(JOptionPane.showConfirmDialog(DialogPosition.owner(this),new Object[]{tr("Contraseña para abrir una conexión independiente:"),profile.name(),field},tr("Operación SQL"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;password=field.getPassword();}
            String selected=target==session?queryPanel.activeDatabase():java.util.Objects.toString(target.connection().getCatalog(),"");String table="";
            if(item!=null){if(item.kind()==SchemaItem.Kind.SCHEMA)selected=item.name();else if(item.catalog()!=null&&!item.catalog().isBlank())selected=item.catalog();if(item.kind()==SchemaItem.Kind.TABLE||item.kind()==SchemaItem.Kind.VIEW)table=item.name();}
            SqlTransferDialog dialog = profile.type() == DatabaseType.H2
                    ? new SqlTransferDialog(this, target, importing, selected, table)
                    : new SqlTransferDialog(this, profile, password, importing, selected, table);
            if (sourceFile != null) dialog.selectImportFile(sourceFile);
            dialog.setVisible(true);
            if(dialog.restored())refreshConnectionObjects(target);
            if (dialog.rehearsalBackup() != null) {
                addToolTab(tr(BackupRehearsalPanel.TITLE), new BackupRehearsalPanel(dialog.rehearsalBackup()));
            }
        }catch(Exception error){showError(tr("Operación SQL"),error);}finally{if(password!=null)Arrays.fill(password,'\0');}
    }

    private void insertTemplate(JdbcSession target, String sql) {
        activateSession(target);
        insertTemplate(sql);
    }

    private void insertTemplate(String sql) {
        setWorkspaceVisible(true);
        queryPanel.showActiveQuery();
        queryPanel.insertSql(sql);
    }

    private void activateDatabase(JdbcSession target, SchemaItem item) {
        String database = item.catalog() != null && !item.catalog().isBlank() ? item.catalog() : item.name();
        if (target != null && target.profile().type() == DatabaseType.POSTGRESQL
                && item.kind() == SchemaItem.Kind.SCHEMA
                && !isCurrentPostgresDatabase(target, database)) {
            switchPostgresDatabase(target, database);
            return;
        }
        activateSession(target);
        queryPanel.selectDatabase(database);
        queryPanel.showActiveQuery();
        setStatus(new Object[]{UiLanguage.key("Base activa: "), database});
    }

    private void selectObjectDatabase(JdbcSession target,SchemaItem item){
        if(target==null||item==null||!target.isOpen())return;activateSession(target);
        String database=item.kind()==SchemaItem.Kind.SCHEMA?item.name():item.catalog()!=null&&!item.catalog().isBlank()?item.catalog():item.schema();
        if (target.profile().type() == DatabaseType.POSTGRESQL
                && item.kind() == SchemaItem.Kind.SCHEMA
                && !isCurrentPostgresDatabase(target, database)) {
            setStatus(new Object[]{UiLanguage.key("Base PostgreSQL descubierta: "), database,
                    UiLanguage.key(". Haz clic para abrirla.")});
            return;
        }
        if(database!=null&&!database.isBlank()){queryPanel.selectDatabase(database);setStatus(new Object[]{UiLanguage.key("Base activa: "),database});}
    }

    private String currentPostgresDatabase(JdbcSession target) {
        if (target == null || !target.isOpen()) return "";
        try {
            String catalog = target.connection().getCatalog();
            if (catalog != null && !catalog.isBlank()) return catalog;
        } catch (SQLException ignored) { }
        return target.profile().database();
    }

    private boolean isCurrentPostgresDatabase(JdbcSession target, String database) {
        return database != null && !database.isBlank()
                && database.equals(currentPostgresDatabase(target));
    }

    /** Reopens a PostgreSQL profile on the selected database, retaining SSH settings. */
    private void switchPostgresDatabase(JdbcSession target, String database) {
        switchPostgresDatabase(target, database, () -> {});
    }

    private void switchPostgresDatabase(JdbcSession target, String database, Runnable ready) {
        if (target == null || !target.isOpen() || database == null || database.isBlank()) return;
        if (isCurrentPostgresDatabase(target, database)) { ready.run(); return; }
        if (!queryPanel.canSwitchPostgresDatabase()) {
            setStatus(tr("Termina la consulta o guarda los cambios antes de cambiar de base."));
            return;
        }
        try {
            if (!target.getAutoCommit() || com.nexodb.db.ManagedConnection.hasActiveTransaction(target.connection())) {
                setStatus(tr("Confirma o revierte la transacción y activa Auto-commit antes de cambiar de base PostgreSQL."));
                return;
            }
        } catch (SQLException error) {
            showError(tr("No se pudo comprobar la transacción de PostgreSQL"), error);
            return;
        }
        for (Component component : workspaceTabs.getComponents()) {
            if (component instanceof TableWorkbenchPanel table && table.session() == target && !table.canClose()) return;
        }
        ConnectionProfile base = profileStore.load().stream()
                .filter(profile -> profile.id().equals(target.profile().id()))
                .findFirst().orElse(target.profile());
        if (base.ssh().enabled() && base.host().equals("127.0.0.1") && base.port() == target.profile().port()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),
                    tr("No se encontró el perfil original para reconstruir el túnel SSH. Edita y guarda la conexión antes de cambiar de base."),
                    tr("PostgreSQL por SSH"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        char[] password = new char[0];
        char[] sshSecret = new char[0];
        try {
            if (base.authenticationMode() != com.nexodb.model.AuthenticationMode.WINDOWS) {
                if (secretStore.has(base.id())) {
                    char[] stored = secretStore.load(base.id());
                    if (stored != null) password = stored;
                } else {
                    JPasswordField field = new JPasswordField(24);
                    if (JOptionPane.showConfirmDialog(DialogPosition.owner(this),
                            new Object[]{tr("Contraseña de PostgreSQL para abrir ") + database + ":", field},
                            tr("Cambiar base PostgreSQL"), JOptionPane.OK_CANCEL_OPTION,
                            JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
                    password = field.getPassword();
                }
            }
            if (base.ssh().enabled()) {
                String sshId = SshConfig.secretId(base.id());
                if (secretStore.has(sshId)) {
                    char[] stored = secretStore.load(sshId);
                    if (stored != null) sshSecret = stored;
                } else if (base.ssh().authentication() == SshConfig.Authentication.PASSWORD) {
                    JPasswordField field = new JPasswordField(24);
                    if (JOptionPane.showConfirmDialog(DialogPosition.owner(this),
                            new Object[]{tr("Contraseña SSH para reconstruir el túnel:"), field},
                            tr("Credenciales SSH"), JOptionPane.OK_CANCEL_OPTION,
                            JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
                    sshSecret = field.getPassword();
                }
            }
        } catch (Exception error) {
            showError(tr("No se pudieron recuperar las credenciales"), rootCause(error));
            Arrays.fill(password, '\0');
            Arrays.fill(sshSecret, '\0');
            return;
        }
        queryPanel.setExternalBusy(true);
        setBusy(true);
        setStatus(new Object[]{UiLanguage.key("Abriendo PostgreSQL: "), database, "…"});
        final char[] selectedPassword = password;
        final char[] selectedSshSecret = sshSecret;
        new SwingWorker<JdbcSession, Void>() {
            @Override protected JdbcSession doInBackground() throws Exception {
                try {
                    ConnectionProfile selected = PostgresSupport.withDatabase(base, database);
                    JdbcSession opened = JdbcSession.open(selected, selectedPassword, selectedSshSecret, value ->
                            SwingUtilities.invokeLater(() -> setStatus(new Object[]{
                                    UiLanguage.key("Abriendo PostgreSQL: "), database, " (", value, "%)"})));
                    if (!database.equals(currentPostgresDatabase(opened))) {
                        opened.close();
                        throw new SQLException("PostgreSQL abrió una base distinta de la seleccionada.");
                    }
                    return opened;
                } finally {
                    Arrays.fill(selectedPassword, '\0');
                    Arrays.fill(selectedSshSecret, '\0');
                }
            }

            @Override protected void done() {
                boolean activated = false;
                try {
                    JdbcSession next = get();
                    if (sessions.get(target.profile().id()) != target) {
                        closeSpecificSession(next);
                        return;
                    }
                    JdbcSession previous = sessions.put(target.profile().id(), next);
                    if (previous != null && previous != next) {
                        removeConnectionNode(previous);
                        removeWorkspaceTabs(previous);
                        closeSpecificSession(previous);
                    }
                    if (session == target) {
                        activateSession(next);
                        activated = true;
                    }
                    refreshConnectionObjects(next);
                    setStatus(new Object[]{UiLanguage.key("Base PostgreSQL activa: "), database});
                } catch (Exception error) {
                    showError(tr("No se pudo abrir la base PostgreSQL"), rootCause(error));
                } finally {
                    queryPanel.setExternalBusy(false);
                    setBusy(false);
                }
                if (activated) ready.run();
            }
        }.execute();
    }

    private void openDefinition(JdbcSession target, SchemaItem item) {
        if (target == null || !target.isOpen()) return;
        selectObjectDatabase(target,item);
        if (target.profile().type() == DatabaseType.SQLSERVER && item.kind() == SchemaItem.Kind.EVENT) {
            insertTemplate(target, "-- SQL Server: las notificaciones de eventos requieren Service Broker\nCREATE EVENT NOTIFICATION "
                    + StoredObjectService.quoteSqlServer(item.name()) + "\nON DATABASE\nFOR DDL_DATABASE_LEVEL_EVENTS\nTO SERVICE_BROKER (SERVICE_NAME = N'//TuServicio');\n");
            return;
        }
        if(StoredObjectService.supported(target.profile().type())){editStoredObject(target,item);return;}
        activateSession(target);
        setStatus(new Object[]{UiLanguage.key("Leyendo definición de "), item.name(), "…"});
        setBusy(true);
        new SwingWorker<String, Void>() {
            @Override protected String doInBackground() throws Exception {
                if (target.profile().type() == DatabaseType.SQLSERVER) {
                    return readSqlServerDefinition(target, item);
                }
                String command = switch (item.kind()) {
                    case PROCEDURE -> "SHOW CREATE PROCEDURE ";
                    case FUNCTION -> "SHOW CREATE FUNCTION ";
                    case TRIGGER -> "SHOW CREATE TRIGGER ";
                    case EVENT -> "SHOW CREATE EVENT ";
                    default -> throw new IllegalArgumentException(tr("Este objeto no tiene una definición SQL disponible."));
                };
                QueryResult result = target.execute(command + qualifiedName(target, item), 1);
                if (result.rows().isEmpty()) return "-- No se encontró la definición de " + qualifiedName(target, item) + "\n";
                int createColumn = result.columns().size() - 1;
                for (int i = 0; i < result.columns().size(); i++) {
                    if (result.columns().get(i).toLowerCase().contains("create")) { createColumn = i; break; }
                }
                Object value = result.rows().get(0).get(createColumn);
                return value == null ? "-- Definición vacía\n" : value + ";\n";
            }

            @Override protected void done() {
                try {
                    insertTemplate(get());
                    setStatus(new Object[]{UiLanguage.key("Definición de "), item.name(), UiLanguage.key(" cargada")});
                } catch (Exception error) {
                    showError(tr("No se pudo leer la definición"), rootCause(error));
                } finally {
                    setBusy(false);
                }
            }
        }.execute();
    }

    private String readSqlServerDefinition(JdbcSession target, SchemaItem item) throws SQLException {
        String database = item.catalog() == null ? "" : item.catalog().trim();
        String schema = item.schema() == null || item.schema().isBlank() ? "dbo" : item.schema().trim();
        String objectName = (database.isBlank() ? "" : database + ".") + schema + "." + item.name();
        String definition = null;
        try (PreparedStatement statement = target.connection().prepareStatement(
                "SELECT OBJECT_DEFINITION(OBJECT_ID(?))")) {
            statement.setString(1, objectName);
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next()) definition = rows.getString(1);
            }
        }
        if (definition != null && !definition.isBlank()) return definition.stripTrailing() + "\n";
        // Encrypted modules and some older drivers return NULL from
        // OBJECT_DEFINITION; sp_helptext still provides the readable lines.
        StringBuilder text = new StringBuilder();
        try (PreparedStatement statement = target.connection().prepareStatement("EXEC sys.sp_helptext ?")) {
            statement.setString(1, objectName);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) text.append(Objects.toString(rows.getString(1), ""));
            }
        } catch (SQLException ignored) {
            // Fall through to a useful, actionable message below.
        }
        if (text.length() > 0) return text.toString().stripTrailing() + "\n";
        return "-- SQL Server no devolvió la definición de " + objectName
                + ". Puede estar cifrada o faltar VIEW DEFINITION.\n";
    }

    private void refreshNode(LazyNode node) {
        node.loaded = false;
        node.removeAllChildren();
        node.add(placeholder(node.nodeSession()));
        objectModel.reload(node);
        loadNode(node);
    }

    private String qualifiedName(JdbcSession target, SchemaItem item) {
        if(target!=null&&target.profile().type()==DatabaseType.SQLSERVER&&item.catalog()!=null&&!item.catalog().isBlank())
            return quoteIdentifier(target,item.catalog())+"."+(item.schema()==null||item.schema().isBlank()?"":quoteIdentifier(target,item.schema()))+"."+quoteIdentifier(target,item.name());
        String namespace;
        if (target != null && (target.profile().type() == DatabaseType.MYSQL || target.profile().type() == DatabaseType.MARIADB)) {
            namespace = item.catalog() != null && !item.catalog().isBlank() ? item.catalog() : item.schema();
        } else {
            namespace = item.schema() != null && !item.schema().isBlank() ? item.schema() : item.catalog();
        }
        return (namespace == null || namespace.isBlank() ? "" : quoteIdentifier(target, namespace) + ".") + quoteIdentifier(target, item.name());
    }

    private String qualifiedNamespace(JdbcSession target, SchemaItem item) {
        String namespace = item.catalog() != null && !item.catalog().isBlank() ? item.catalog() : item.schema();
        return namespace == null || namespace.isBlank() ? "" : quoteIdentifier(target, namespace) + ".";
    }

    private String quoteIdentifier(JdbcSession target, String name) {
        if (name == null || name.isBlank()) return "";
        try {
            String quote = target.connection().getMetaData().getIdentifierQuoteString();
            quote = quote == null ? "" : quote.trim();
            return quote.isBlank() ? name : quote + name.replace(quote, quote + quote) + quote;
        } catch (SQLException ignored) {
            return name;
        }
    }

    private static void copyText(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    private static boolean isProgrammableObject(SchemaItem.Kind kind) {
        return kind == SchemaItem.Kind.PROCEDURE || kind == SchemaItem.Kind.FUNCTION
                || kind == SchemaItem.Kind.TRIGGER || kind == SchemaItem.Kind.EVENT;
    }

    private static boolean isGroup(SchemaItem.Kind kind) {
        return kind == SchemaItem.Kind.TABLES || kind == SchemaItem.Kind.VIEWS
                || kind == SchemaItem.Kind.PROCEDURES || kind == SchemaItem.Kind.SYSTEM_PROCEDURES || kind == SchemaItem.Kind.FUNCTIONS
                || kind == SchemaItem.Kind.TRIGGERS || kind == SchemaItem.Kind.EVENTS;
    }

    private static String groupLabel(SchemaItem.Kind kind) {
        return switch (kind) {
            case TABLES -> tr("Tablas");
            case VIEWS -> tr("Vistas");
            case PROCEDURES -> tr("Procedimientos almacenados");
            case SYSTEM_PROCEDURES -> tr("Procedimientos almacenados del sistema");
            case FUNCTIONS -> tr("Funciones");
            case TRIGGERS -> "Triggers";
            case EVENTS -> tr("Eventos");
            default -> kind.name();
        };
    }

    private static String quote(String name, String quote, boolean addDot) {
        if (name == null || name.isBlank()) return "";
        String value = quote.isBlank() ? name : quote + name.replace(quote, quote + quote) + quote;
        return addDot ? value + "." : value;
    }

    private void resetObjectTree(String label) {
        objectRoot.removeAllChildren();
        objectRoot.setUserObject(new SchemaItem(SchemaItem.Kind.ROOT, "", "", label, ""));
        objectModel.reload();
    }

    private LazyNode placeholder(JdbcSession target) {
        return new LazyNode(new SchemaItem(SchemaItem.Kind.COLUMN, "", "", tr("Cargando…"), ""), true, target);
    }

    private void updateConnectionActions() {
        boolean connected = session != null && session.isOpen();
        ConnectionProfile selected = profileList.getSelectedValue();
        connectButton.setEnabled(selected != null && !sessions.containsKey(selected.id())
                && !readingConnectionCredentials.contains(selected.id()) && !connectingProfiles.contains(selected.id()));
        disconnectButton.setEnabled(connected);
        refreshButton.setEnabled(connected || !interruptedConnections.isEmpty());
        compareButton.setEnabled(connected);
    }

    private void compareSchemas() {
        if (session == null || !session.isOpen()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Conecta primero una base de datos."), tr("Comparar esquemas"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        new SchemaCompareDialog(this, session, new ArrayList<>(sessions.values()), this::insertTemplate, schemaChoices,
                this::openComparedRoutine).showDialog();
    }

    private void openComparedRoutine(JdbcSession target, com.nexodb.db.RoutineTransfer.Replacement comparison) {
        var item = comparison.item();
        String editorName = "stored-object-editor:" + StoredObjectFormatStore.key(target.profile(), item);
        for (int index = 0; index < workspaceTabs.getTabCount(); index++) {
            if (editorName.equals(workspaceTabs.getComponentAt(index).getName())) {
                workspaceTabs.setSelectedIndex(index);
                setStatus(tr("La rutina ya está abierta. Cierra su editor para revisar el reemplazo."));
                return;
            }
        }
        var panel = new StoredObjectEditorPanel(target, item, comparison.original(), this::storedObjectDefinitionChanged);
        panel.setReplacementDraft(comparison.sql());
        addToolTab(tr("Revisar reemplazo") + " · " + item.name(), panel);
    }

    private void compareMappedData() {
        var active = session;
        var available = sessions.values().stream().filter(JdbcSession::supportsReadOnlySibling).filter(JdbcSession::isOpen).toList();
        if (active == null || available.isEmpty()) {
            JOptionPane.showMessageDialog(this, tr("Conecta primero una base de datos."), tr("Comparar datos"),
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        new MappedComparisonDialog(this, available.contains(active) ? active : available.get(0), available).setVisible(true);
    }

    private void compareData() {
        if (session == null || !session.isOpen()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Conecta primero una base de datos."), tr("Comparar datos"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        new DataCompareDialog(this, session, new ArrayList<>(sessions.values()), this::insertTemplate, dataChoices).showDialog();
    }

    private void manageUsers() {
        if (session == null || !session.isOpen()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Conecta primero una base de datos."), tr("Administrar usuarios"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        new UserManagerDialog(this, session).showDialog();
    }

    private void setStatus(String text) { UiLanguage.text(status, UiLanguage.caption(text == null ? "" : text)); }
    private void setStatus(Object[] parts) { UiLanguage.text(status, parts); }

    private void setBusy(boolean busy) {
        Runnable update = () -> {
            busyDepth = Math.max(0, busyDepth + (busy ? 1 : -1));
            busyBar.setVisible(busyDepth > 0);
        };
        if (SwingUtilities.isEventDispatchThread()) update.run(); else SwingUtilities.invokeLater(update);
    }

    private boolean exitApplication() {
        if(!canCloseStoredWorkspaces())return false;
        if(!confirmScheduledTaskHandoff())return false;
        for(Component component:workspaceTabs.getComponents())if(component instanceof TableWorkbenchPanel table&&!table.canClose())return false;
        for(Component component:workspaceTabs.getComponents())if(component instanceof SqlProjectPanel project&&!project.canClose())return false;
        for(Component component:workspaceTabs.getComponents())if(component instanceof com.nexodb.reporting.ui.ReportDesignerPanel report&&!report.canClose())return false;
        for(Component component:workspaceTabs.getComponents())if(component instanceof ExecutionPlanPanel plan&&!plan.canClose())return false;
        if(!queryPanel.confirmDiscardResults())return false;
        if(!queryPanel.saveDraftBeforeClose())return false;
        try { if (workspaceLayouts != null) saveWorkspace(AppSettings.get("workspace.last", tr("Predeterminado"))); }
        catch (Exception error) { setStatus(tr("No se pudo guardar el espacio de trabajo: ") + error.getMessage()); }
        queryPanel.disposePanel();
        for(Component component:workspaceTabs.getComponents())if(component instanceof VisualDatabasePanel visual)visual.disposePanel();
        for (Component component : workspaceTabs.getComponents()) {
            if (component instanceof DatabaseDevOpsPanel devOps) devOps.disposePanel();
            else if (component instanceof DataQualityPanel quality) quality.disposePanel();
            else if (component instanceof DataSearchPanel search) search.disposePanel();
        }
        for(Component component:workspaceTabs.getComponents())if(component instanceof DataDictionaryPanel dictionary)dictionary.disposePanel();
        for(Component component:workspaceTabs.getComponents())if(component instanceof DataLineagePanel lineage)lineage.disposePanel();
        for(Component component:workspaceTabs.getComponents())if(component instanceof MigrationPanel migrations)migrations.disposePanel();
        closeAllSessions();
        for(Component component:workspaceTabs.getComponents())if(component instanceof StoredProcedureDebugPanel debug)debug.dispose();
        for(Component component:workspaceTabs.getComponents())if(component instanceof com.nexodb.reporting.ui.ReportDesignerPanel report)report.dispose();
        for(Component component:workspaceTabs.getComponents())if(component instanceof AiAssistantPanel ai)ai.dispose();
        for(Component component:workspaceTabs.getComponents())if(component instanceof BackgroundOperationsPanel operations)operations.disposePanel();
        for(Component component:workspaceTabs.getComponents())if(component instanceof ServerMonitorPanel monitor)monitor.disposePanel();
        for(Component component:workspaceTabs.getComponents())if(component instanceof AuditPanel audit)audit.disposePanel();
        recoveryTimer.stop();workspaceRecovery.cleanShutdown();
        BackgroundOperations.removeListener(operationsListener);
        dispose();
        return true;
    }

    void restartApplication() {
        if (!exitApplication()) return;
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String packaged = System.getProperty("jpackage.app-path", "").trim();
            if (os.contains("mac")) {
                Path app = findMacApplication(packaged);
                if (app != null) new ProcessBuilder("/usr/bin/open", "-n", app.toString()).start();
                else launchJavaFallback();
            } else if (!packaged.isBlank() && Files.isRegularFile(Path.of(packaged))) {
                new ProcessBuilder(packaged).start();
            } else launchJavaFallback();
            System.exit(0);
        } catch (Exception error) {
            JOptionPane.showMessageDialog(null, tr("No se pudo reiniciar AdisDB. Ábrelo nuevamente para aplicar la apariencia."), tr("Reiniciar AdisDB"), JOptionPane.WARNING_MESSAGE);
        }
    }
    private static void launchJavaFallback() throws IOException {
        String java = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java").toString();
        new ProcessBuilder(java, "-cp", System.getProperty("java.class.path", ""), "com.nexodb.App").start();
    }
    private static Path findMacApplication(String configured) {
        try {
            if (!configured.isBlank()) {
                Path current = Path.of(configured).toAbsolutePath().normalize();
                while (current != null) {
                    if (current.getFileName() != null && current.getFileName().toString().endsWith(".app") && Files.isDirectory(current)) return current;
                    current = current.getParent();
                }
            }
            var source = MainFrame.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            Path current = Path.of(source).toAbsolutePath().normalize();
            while (current != null) {
                if (current.getFileName() != null && current.getFileName().toString().endsWith(".app") && Files.isDirectory(current)) return current;
                current = current.getParent();
            }
        } catch (Exception ignored) { }
        return null;
    }
    private boolean confirmScheduledTaskHandoff(){List<com.nexodb.db.ScheduledTasks.Task> running=scheduledTasks.runningTasks();if(running.isEmpty())return true;String names=running.stream().map(com.nexodb.db.ScheduledTasks.Task::name).limit(5).collect(java.util.stream.Collectors.joining("\n• ","• ",running.size()>5?"\n…":""));com.nexodb.tools.ExternalTaskScheduler.Status external=com.nexodb.tools.ExternalTaskScheduler.configured().status();if(!external.installed()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Hay tareas todavía en ejecución:")+"\n"+names+"\n\n"+tr("AdisDB no se cerrará porque el ejecutor externo no está instalado. Espera a que terminen o actívalo desde Tareas programadas."),tr("Tareas en ejecución"),JOptionPane.WARNING_MESSAGE);return false;}return JOptionPane.showConfirmDialog(DialogPosition.owner(this),tr("Hay tareas todavía en ejecución:")+"\n"+names+"\n\n"+tr("Al cerrar se interrumpirá la conexión actual y la tarea quedará pendiente. El ejecutor externo la reintentará en pocos minutos. ¿Cerrar ahora?"),tr("Continuar tareas con AdisDB cerrado"),JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.YES_OPTION;}
    private boolean canCloseStoredWorkspaces(){for(Component component:workspaceTabs.getComponents()){if(component instanceof StoredObjectEditorPanel editor&&!editor.canClose())return false;if(component instanceof StoredProcedureDebugPanel debug&&!debug.canClose())return false;}return true;}

    private void showError(String title, Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) message = error.toString();
        JOptionPane.showMessageDialog(DialogPosition.owner(this), message, title, JOptionPane.ERROR_MESSAGE);
    }

    private static Throwable rootCause(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause;
    }

    private static final class LazyNode extends DefaultMutableTreeNode {
        private boolean loaded;
        private final JdbcSession nodeSession;
        LazyNode(SchemaItem item, boolean loaded) { this(item, loaded, null); }
        LazyNode(SchemaItem item, boolean loaded, JdbcSession nodeSession) {
            super(item);
            this.loaded = loaded;
            this.nodeSession = nodeSession;
        }
        SchemaItem item() { return (SchemaItem) getUserObject(); }
        JdbcSession nodeSession() { return nodeSession; }
    }

    private static final class ProfileRenderer extends DefaultListCellRenderer {
        @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
            JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
            label.setBorder(new EmptyBorder(6, 9, 6, 9));
            label.setIcon(value instanceof ConnectionProfile profile
                    ? IconFactory.database(profile.type(), 28)
                    : IconFactory.of(IconFactory.Kind.DATABASE, 28));
            label.setIconTextGap(10);
            if (value instanceof ConnectionProfile profile) {
                String target = profile.host().isBlank() ? profile.database() : profile.host() + (profile.port() > 0 ? ":" + profile.port() : "");
                label.setText("<html><b>" + html(profile.name()) + "</b><br><span style='font-size:10px'>"
                        + html(profile.type().displayName()) + (target.isBlank() ? "" : " · " + html(target)) + "</span></html>");
            }
            return label;
        }

        private static String html(String text) {
            return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }

    private static final class ObjectTreeRenderer extends DefaultTreeCellRenderer {
        @Override public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded,
                                                                 boolean leaf, int row, boolean focus) {
            JLabel label = (JLabel) super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, focus);
            if (value instanceof LazyNode node) {
                if (isGroup(node.item().kind())) label.setText(groupLabel(node.item().kind()));
                if (node.item().kind() == SchemaItem.Kind.ROOT && node.nodeSession() == null) {
                    int count = connectionCount(node);
                    label.setText(tr("Conexiones activas") + (count == 0 ? "" : " (" + count + ")"));
                }
                if (node.item().kind() == SchemaItem.Kind.ROOT && node.nodeSession() != null) {
                    label.setIcon(DatabaseExplorerIcons.engine(node.nodeSession().profile().type(), 18));
                    label.setBorder(new EmptyBorder(2, 3, 2, 4));
                    return label;
                }
                DatabaseType engine = node.nodeSession() == null
                        ? DatabaseType.GENERIC : node.nodeSession().profile().type();
                if (node.item().kind() == SchemaItem.Kind.SERVER_CATEGORY
                        && node.item().detail() != null
                        && node.item().detail().toLowerCase(Locale.ROOT).startsWith("engine:")) {
                    try { engine = DatabaseType.valueOf(node.item().detail().substring("engine:".length()).toUpperCase(Locale.ROOT)); }
                    catch (IllegalArgumentException ignored) { engine = DatabaseType.GENERIC; }
                    label.setText(node.item().name());
                    label.setIcon(DatabaseExplorerIcons.engine(engine, 18));
                    label.setBorder(new EmptyBorder(2, 3, 2, 4));
                    return label;
                }
                String iconDetail = node.item().kind() == SchemaItem.Kind.SERVER_ACTION
                        ? Objects.toString(node.item().detail(), "") + " " + Objects.toString(node.item().name(), "")
                        : node.item().detail();
                label.setIcon(DatabaseExplorerIcons.object(engine, node.item().kind(), iconDetail, 17));
                label.setBorder(new EmptyBorder(2, 3, 2, 4));
            }
            return label;
        }

        private static int connectionCount(LazyNode node) {
            if (node.item().kind() == SchemaItem.Kind.ROOT && node.nodeSession() != null) return 1;
            if (node.item().kind() != SchemaItem.Kind.ROOT
                    && !(node.item().kind() == SchemaItem.Kind.SERVER_CATEGORY
                    && node.item().detail() != null
                    && node.item().detail().toLowerCase(Locale.ROOT).startsWith("engine:"))) return 0;
            int count = 0;
            for (int i = 0; i < node.getChildCount(); i++) {
                Object child = node.getChildAt(i);
                if (child instanceof LazyNode nested) count += connectionCount(nested);
            }
            return count;
        }
    }

    /** SSMS-style auto-hidden explorer tab. It keeps the workspace usable while
     * leaving a discoverable vertical label at the edge of the window. */
    private final class VerticalExplorerTab extends JComponent {
        VerticalExplorerTab() {
            setPreferredSize(new Dimension(35, 170));
            setMinimumSize(new Dimension(35, 80));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(tr("Mostrar explorador de objetos"));
        }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setColor(ThemeManager.chrome());
                g.fillRect(0, 0, getWidth(), getHeight());
                // Keep the collapsed tab quiet and aligned like SSMS: the label
                // sits near the top edge instead of being centered over the full
                // height of the window.
                g.setColor(ThemeManager.muted());
                Font base = UIManager.getFont("Label.font");
                g.setFont((base == null ? getFont() : base).deriveFont(Font.PLAIN, 13f));
                g.rotate(-Math.PI / 2);
                String text = tr("Explorador de objetos");
                int textWidth = g.getFontMetrics().stringWidth(text);
                int x = -(textWidth + 10);
                int y = getWidth() / 2 + 5;
                g.drawString(text, x, y);
            } finally {
                g.dispose();
            }
        }
    }

    private static final class SearchResultRenderer extends DefaultListCellRenderer {
        @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
            JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
            label.setBorder(new EmptyBorder(5, 7, 5, 7));
            if (value instanceof SchemaItem item) {
                IconFactory.Kind icon = switch (item.kind()) {
                    case VIEW -> IconFactory.Kind.VIEW;
                    case PROCEDURE -> IconFactory.Kind.PROCEDURE;
                    case FUNCTION -> IconFactory.Kind.FUNCTION;
                    case TRIGGER -> IconFactory.Kind.TRIGGER;
                    case EVENT -> IconFactory.Kind.EVENT;
                    default -> IconFactory.Kind.TABLE;
                };
                label.setIcon(IconFactory.of(icon, 18));
                String namespace = item.catalog() != null && !item.catalog().isBlank() ? item.catalog() : item.schema();
                label.setText("<html><b>" + html(item.name()) + "</b>"
                        + "<br><span>" + html(item.detail())
                        + (namespace == null || namespace.isBlank() ? "" : " · " + html(namespace)) + "</span></html>");
            }
            return label;
        }

        private static String html(String text) {
            return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }
}

