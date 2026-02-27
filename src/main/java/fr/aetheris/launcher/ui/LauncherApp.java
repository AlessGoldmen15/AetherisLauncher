package fr.aetheris.launcher.ui;

import fr.aetheris.launcher.app.LauncherVersion;
import fr.aetheris.launcher.config.LauncherPaths;
import fr.aetheris.launcher.model.LauncherConfig;
import fr.aetheris.launcher.model.auth.LoginResponse;
import fr.aetheris.launcher.model.ServerEntry;
import fr.aetheris.launcher.service.ConfigService;
import fr.aetheris.launcher.service.auth.AuthApiClient;
import fr.aetheris.launcher.service.auth.AuthApiServer;
import fr.aetheris.launcher.service.auth.AuthUserStore;
import fr.aetheris.launcher.service.auth.MicrosoftDeviceAuthService;
import fr.aetheris.launcher.service.auth.PasswordHasher;
import fr.aetheris.launcher.service.launch.MinecraftBootstrapService;
import fr.aetheris.launcher.service.server.MinecraftStatusService;
import fr.aetheris.launcher.util.Ints;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.FadeTransition;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.time.Instant;
import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Path;
import java.nio.file.Files;

public class LauncherApp extends Application {
    private static final String SUPPORT_URL = "https://play.aetheris.workers.dev/";

    private final LauncherPaths paths = new LauncherPaths();
    private final ConfigService configService = new ConfigService(paths.configPath());
    private final MinecraftBootstrapService bootstrapService = new MinecraftBootstrapService();
    private final MinecraftStatusService minecraftStatusService = new MinecraftStatusService();
    private final AuthApiServer authApiServer = new AuthApiServer(
            new AuthUserStore(paths.authUsersPath(), new PasswordHasher()),
            8765
    );
    private final AuthApiClient authApiClient = new AuthApiClient("http://127.0.0.1:8765");
    private final MicrosoftDeviceAuthService microsoftAuthService = new MicrosoftDeviceAuthService();

    private LauncherConfig currentConfig;
    private ServerEntry currentServer;
    private Timeline statusTimeline;
    private double dragOffsetX;
    private double dragOffsetY;

    private Label serverTargetLabel;
    private Label serverAddressLabel;
    private Label serverStatusLabel;
    private Label pingLabel;
    private Label playersLabel;
    private Label avatarLabel;
    private Button accountButton;
    private String sessionToken = "";
    private String refreshToken = "";
    private Instant accessTokenExpiresAt = Instant.EPOCH;
    private Label launchInfoLabel;
    private ProgressBar launchProgressBar;

    private enum SidebarSection {
        HOME,
        SETTINGS,
        PROFILE
    }

    private record StartupData(LauncherConfig config, ServerEntry server) {
    }

    @Override
    public void start(Stage stage) {
        stage.initStyle(StageStyle.UNDECORATED);

        long popupShownAt = System.currentTimeMillis();
        LoadingPopup startupPopup = showLoadingPopup(null, "Aetheris Launcher", "Installation du launcher...", false);
        CompletableFuture
                .supplyAsync(() -> {
                    updateStartupPopup(startupPopup, 0.10, "Creation des dossiers...");
                    Path dataDir = paths.configPath().getParent();
                    if (dataDir != null) {
                        try {
                            Files.createDirectories(dataDir);
                        } catch (Exception e) {
                            throw new RuntimeException("Impossible de creer le dossier launcher", e);
                        }
                    }

                    updateStartupPopup(startupPopup, 0.35, "Creation de la configuration...");
                    LauncherConfig loadedConfig = configService.load();
                    if (!Files.exists(paths.configPath())) {
                        configService.save(LauncherConfig.defaults());
                        loadedConfig = configService.load();
                    }

                    updateStartupPopup(startupPopup, 0.62, "Initialisation des comptes...");
                    authApiServer.start();

                    updateStartupPopup(startupPopup, 0.84, "Validation des fichiers launcher...");
                    ServerEntry selectedServer = loadedConfig.selectedServer() != null
                            ? loadedConfig.selectedServer()
                            : LauncherConfig.defaults().selectedServer();
                    updateStartupPopup(startupPopup, 1.0, "Installation terminee");
                    return new StartupData(loadedConfig, selectedServer);
                })
                .whenComplete((data, ex) -> Platform.runLater(() -> {
                    long elapsed = System.currentTimeMillis() - popupShownAt;
                    long remaining = Math.max(0L, 2200L - elapsed);
                    PauseTransition hold = new PauseTransition(Duration.millis(remaining));
                    hold.setOnFinished(evt -> {
                        startupPopup.close();
                        if (ex != null) {
                            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                            showError("Erreur", "Initialisation du launcher impossible: " + cause.getMessage());
                            Platform.exit();
                            return;
                        }

                        currentConfig = data.config();
                        currentServer = data.server();
                        try {
                            stage.getIcons().add(new Image(getClass().getResourceAsStream("/ui/icon.png")));
                        } catch (Exception ignored) {
                        }

                        stage.setScene(buildLoginScene(stage));
                        stage.setTitle("Aetheris Launcher");
                        stage.setResizable(false);
                        applyWindowSettings(stage);
                        stage.setOnCloseRequest(e -> stopStatusTimeline());
                        stage.show();
                    });
                    hold.play();
                }));
    }

    private void updateStartupPopup(LoadingPopup popup, double progress, String message) {
        Platform.runLater(() -> {
            popup.setProgress(progress);
            popup.setMessage(message);
        });
    }

    private Scene buildLoginScene(Stage stage) {
        StackPane background = buildBackground(stage);

        Label header = new Label("Connexion");
        header.setStyle("-fx-text-fill: white; -fx-font-size: 36; -fx-font-weight: 900;");

        Label subtitle = new Label("Connecte-toi pour acceder au launcher");
        subtitle.setStyle("-fx-text-fill: rgba(237,245,249,0.90); -fx-font-size: 13;");

        TextField usernameField = new TextField(currentConfig.username());
        usernameField.setPromptText("Pseudo");
        styleLoginField(usernameField);

        PasswordField passwordField = new PasswordField();
        passwordField.setPromptText("Mot de passe");
        styleLoginField(passwordField);

        Label errorLabel = new Label();
        errorLabel.setStyle("-fx-text-fill: #ff8484; -fx-font-size: 12; -fx-font-weight: 700;");
        errorLabel.setVisible(false);
        errorLabel.setManaged(false);

        Button loginButton = new Button("Se connecter");
        loginButton.setCursor(Cursor.HAND);
        loginButton.setStyle("-fx-background-color: #f57e21; -fx-text-fill: white; -fx-font-size: 14; -fx-font-weight: 800; -fx-background-radius: 8; -fx-padding: 10 26 10 26;");

        Button msButton = new Button("Connexion Microsoft");
        msButton.setCursor(Cursor.HAND);
        msButton.setStyle("-fx-background-color: rgba(255,255,255,0.14); -fx-text-fill: #f2f6f8; -fx-font-size: 12; -fx-font-weight: 700; -fx-background-radius: 8;");
        msButton.setOnAction(e -> {
            msButton.setDisable(true);
            errorLabel.setManaged(false);
            errorLabel.setVisible(false);
            CompletableFuture
                    .supplyAsync(() -> microsoftAuthService.startDeviceCode())
                    .thenAccept(start -> Platform.runLater(() -> {
                        if (!start.ok()) {
                            msButton.setDisable(false);
                            errorLabel.setText("Microsoft indisponible: " + start.error());
                            errorLabel.setManaged(true);
                            errorLabel.setVisible(true);
                            return;
                        }

                        microsoftAuthService.openBrowser(start.verificationUriComplete());
                        showInfo("Microsoft Login", "Code: " + start.userCode() + "\nURL: " + start.verificationUri());

                        CompletableFuture
                                .supplyAsync(() -> microsoftAuthService.pollForLogin(start))
                                .thenAccept(msResult -> Platform.runLater(() -> {
                                    msButton.setDisable(false);
                                    if (!msResult.ok()) {
                                        errorLabel.setText("Echec Microsoft: " + msResult.error());
                                        errorLabel.setManaged(true);
                                        errorLabel.setVisible(true);
                                        return;
                                    }

                                    sessionToken = msResult.accessToken();
                                    refreshToken = msResult.refreshToken();
                                    accessTokenExpiresAt = Instant.now().plusSeconds(15 * 60);

                                    currentConfig = currentConfig.withUsername(msResult.username());
                                    configService.save(currentConfig);
                                    currentServer = currentConfig.selectedServer() != null ? currentConfig.selectedServer() : currentServer;
                                    stage.setScene(buildMainScene(stage));
                                    startStatusTimeline();
                                    refreshStatusNow();
                                }));
                    }));
        });

        Button registerButton = new Button("Creer un compte");
        registerButton.setCursor(Cursor.HAND);
        registerButton.setStyle("-fx-background-color: rgba(255,255,255,0.10); -fx-text-fill: #f2f6f8; -fx-font-size: 12; -fx-font-weight: 700; -fx-background-radius: 8;");

        Runnable doLogin = () -> {
            String username = usernameField.getText() == null ? "" : usernameField.getText().trim();
            String password = passwordField.getText() == null ? "" : passwordField.getText().trim();
            if (username.isBlank() || password.isBlank()) {
                errorLabel.setText("Pseudo et mot de passe obligatoires.");
                errorLabel.setManaged(true);
                errorLabel.setVisible(true);
                return;
            }
            loginButton.setDisable(true);
            errorLabel.setManaged(false);
            errorLabel.setVisible(false);

            CompletableFuture
                    .supplyAsync(() -> authApiClient.login(username, password))
                    .thenAccept(response -> Platform.runLater(() -> {
                        loginButton.setDisable(false);
                        if (!response.ok()) {
                            errorLabel.setText("Connexion refusee: " + response.error());
                            errorLabel.setManaged(true);
                            errorLabel.setVisible(true);
                            return;
                        }
                        applySession(response);
                        currentConfig = currentConfig.withUsername(response.username());
                        configService.save(currentConfig);
                        currentServer = currentConfig.selectedServer() != null ? currentConfig.selectedServer() : currentServer;
                        stage.setScene(buildMainScene(stage));
                        startStatusTimeline();
                        refreshStatusNow();
                    }));
        };

        loginButton.setOnAction(e -> doLogin.run());
        passwordField.setOnAction(e -> doLogin.run());
        registerButton.setOnAction(e -> {
            String username = usernameField.getText() == null ? "" : usernameField.getText().trim();
            String password = passwordField.getText() == null ? "" : passwordField.getText().trim();
            if (username.isBlank() || password.isBlank()) {
                errorLabel.setText("Pseudo et mot de passe obligatoires.");
                errorLabel.setManaged(true);
                errorLabel.setVisible(true);
                return;
            }
            registerButton.setDisable(true);
            CompletableFuture
                    .supplyAsync(() -> authApiClient.register(username, password))
                    .thenAccept(response -> Platform.runLater(() -> {
                        registerButton.setDisable(false);
                        if (!response.ok()) {
                            errorLabel.setText("Inscription refusee: " + response.error());
                            errorLabel.setManaged(true);
                            errorLabel.setVisible(true);
                            return;
                        }
                        applySession(response);
                        currentConfig = currentConfig.withUsername(response.username());
                        configService.save(currentConfig);
                        currentServer = currentConfig.selectedServer() != null ? currentConfig.selectedServer() : currentServer;
                        stage.setScene(buildMainScene(stage));
                        startStatusTimeline();
                        refreshStatusNow();
                    }));
        });

        ImageView logo = logoView(320, 68);

        HBox authActions = new HBox(10, loginButton, registerButton);
        VBox card = new VBox(10, logo, header, subtitle, usernameField, passwordField, errorLabel, authActions, msButton);
        card.setAlignment(Pos.CENTER_LEFT);
        card.setPadding(new Insets(28));
        card.setMaxWidth(420);
        card.setStyle("-fx-background-color: rgba(6,12,18,0.82); -fx-background-radius: 14; -fx-border-color: rgba(255,255,255,0.10); -fx-border-radius: 14;");

        HBox topBar = buildWindowTopBar(stage, "Aetheris Login");
        VBox overlay = new VBox(14, topBar, card);
        overlay.setPadding(new Insets(8, 10, 10, 10));
        VBox.setMargin(card, new Insets(40, 0, 0, 82));

        StackPane root = new StackPane(background, overlay);
        root.setStyle("-fx-font-family: 'Arial';");
        return new Scene(root, uiWidth(), uiHeight(), Color.TRANSPARENT);
    }

    private Scene buildMainScene(Stage stage) {
        Button playBtn = new Button("Jouer");
        stylePrimary(playBtn);
        playBtn.setGraphic(playGlyph());
        playBtn.setOnAction(e -> {
            if (launchInfoLabel != null) {
                launchInfoLabel.setText("Telechargement des fichiers...");
            }
            if (launchProgressBar != null) {
                launchProgressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
            }
            playBtn.setDisable(true);
            CompletableFuture
                    .supplyAsync(() -> bootstrapService.prepareLaunch(
                            new MinecraftBootstrapService.LaunchRequest(
                                    currentConfig.username(),
                                    sessionToken,
                                    resolveGameFolder(),
                                    "1.18.2",
                                    currentConfig.javaPath(),
                                    currentServer.host(),
                                    currentServer.port()
                            ),
                            (progress, message) -> Platform.runLater(() -> {
                                if (launchProgressBar != null) {
                                    launchProgressBar.setProgress(progress);
                                }
                                if (launchInfoLabel != null) {
                                    int percent = (int) Math.round(progress * 100.0);
                                    launchInfoLabel.setText(message + " (" + percent + "%)");
                                }
                            })
                    ))
                    .thenCompose(plan -> CompletableFuture.runAsync(() -> {
                        try {
                            Platform.runLater(() -> {
                                if (launchInfoLabel != null) {
                                    launchInfoLabel.setText("Lancement du jeu...");
                                }
                            });
                            bootstrapService.launch(plan, resolveGameFolder());
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    }))
                    .whenComplete((ignored, ex) -> {
                        Platform.runLater(() -> {
                            playBtn.setDisable(false);
                            if (launchProgressBar != null) {
                                launchProgressBar.setProgress(0);
                            }
                            if (ex == null) {
                                if (launchInfoLabel != null) {
                                    launchInfoLabel.setText("Minecraft lance. Connexion au serveur...");
                                }
                                return;
                            }
                            if (launchInfoLabel != null) {
                                launchInfoLabel.setText("Echec telechargement/lancement.");
                            }
                            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                            showError("Erreur", "Telechargement/lancement Minecraft impossible: " + cause.getMessage());
                        });
                    });
        });

        VBox sidebar = buildSidebar(stage, SidebarSection.HOME);

        Label badge = new Label("LE PLUS POPULAIRE");
        badge.setStyle("-fx-background-color: rgba(42,57,25,0.65); -fx-text-fill: #f6f7f0; -fx-padding: 4 9 4 9; -fx-background-radius: 10; -fx-font-size: 10; -fx-font-weight: 700;");

        Label title = new Label("AETHERIS");
        title.setStyle("-fx-text-fill: white; -fx-font-size: 72; -fx-font-weight: 900;");

        Label desc = new Label("Aetheris est serveur Mini-Jeux francais. Nous proposons\nune aventure exclusive sur Minecraft !");
        desc.setStyle("-fx-text-fill: rgba(245,249,236,0.92); -fx-font-size: 12;");

        serverTargetLabel = new Label();
        serverTargetLabel.setStyle("-fx-text-fill: rgba(236,247,255,0.90); -fx-font-size: 11; -fx-font-weight: 600;");
        refreshServerTexts();

        HBox playRow = new HBox(10, playBtn);
        playRow.setAlignment(Pos.CENTER_LEFT);
        HBox serverRow = new HBox(8, dot("#ff8d1d"), serverTargetLabel);
        serverRow.setAlignment(Pos.CENTER_LEFT);
        launchInfoLabel = new Label("Pret");
        launchInfoLabel.setStyle("-fx-text-fill: rgba(236,247,255,0.86); -fx-font-size: 11; -fx-font-weight: 700;");
        launchProgressBar = new ProgressBar(0);
        launchProgressBar.setMaxWidth(Double.MAX_VALUE);
        launchProgressBar.setPrefHeight(14);
        launchProgressBar.setStyle("-fx-accent: #0f2f66; -fx-control-inner-background: #000000; -fx-box-border: #000000;");
        Label minVersionLabel = new Label("Version minimale: 1.18+");
        minVersionLabel.setStyle("-fx-text-fill: rgba(236,247,255,0.78); -fx-font-size: 11; -fx-font-weight: 700;");

        Label newsLink = new Label("DERNIERES NEWS");
        newsLink.setStyle("-fx-text-fill: #eaf6df; -fx-font-size: 10; -fx-font-weight: 700;");

        VBox leftBottomCard = new VBox(8);
        leftBottomCard.setPadding(new Insets(10));
        leftBottomCard.setPrefSize(295, 122);
        leftBottomCard.setStyle("-fx-background-color: rgba(3,6,7,0.88); -fx-background-radius: 2;");

        VBox rightBottomCard = new VBox(6);
        rightBottomCard.setPadding(new Insets(8));
        rightBottomCard.setPrefSize(230, 122);
        rightBottomCard.setStyle("-fx-background-color: rgba(5,7,10,0.82); -fx-background-radius: 2; -fx-border-color: rgba(255,255,255,0.10); -fx-border-width: 1;");
        Label weaponTitle = new Label("Titan");
        weaponTitle.setStyle("-fx-text-fill: #e7ecf0; -fx-font-size: 12; -fx-font-weight: 700;");
        Label weaponPrice = new Label("23.00 EUR");
        weaponPrice.setStyle("-fx-text-fill: #fefefe; -fx-font-size: 11;");
        Region weapon = new Region();
        weapon.setPrefSize(110, 60);
        weapon.setStyle("-fx-background-color: rgba(255,255,255,0.08);");
        HBox carousel = new HBox(5, dot("#ff8d1d"), dot("rgba(255,255,255,0.5)"), dot("rgba(255,255,255,0.5)"), dot("rgba(255,255,255,0.5)"), dot("rgba(255,255,255,0.5)"));
        carousel.setAlignment(Pos.CENTER);
        rightBottomCard.getChildren().addAll(weapon, weaponTitle, weaponPrice, carousel);

        HBox bottomCards = new HBox(12, leftBottomCard, rightBottomCard);
        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);
        Label footer = new Label("AETHERIS " + LauncherVersion.CURRENT);
        footer.setStyle("-fx-text-fill: rgba(233,248,255,0.72); -fx-font-size: 10;");

        VBox hero = new VBox(5, badge, title, desc, playRow, serverRow, launchInfoLabel, minVersionLabel, newsLink, bottomCards, spacer, footer);
        hero.setPadding(new Insets(85, 0, 18, 0));
        hero.setMaxWidth(560);
        hero.setStyle("-fx-background-color: transparent;");

        ImageView topRightLogo = logoView(250, 54);
        topRightLogo.setMouseTransparent(true);

        StackPane background = buildBackground(stage);

        StackPane content = new StackPane(hero, topRightLogo);
        StackPane.setAlignment(hero, Pos.TOP_LEFT);
        StackPane.setMargin(hero, new Insets(0, 0, 0, 58));
        StackPane.setAlignment(topRightLogo, Pos.TOP_RIGHT);
        StackPane.setMargin(topRightLogo, new Insets(8, 34, 0, 0));
        HBox.setHgrow(content, Priority.ALWAYS);

        HBox foreground = new HBox(14, sidebar, content);
        foreground.setPadding(new Insets(12, 14, 8, 14));
        foreground.setAlignment(Pos.TOP_LEFT);
        VBox.setVgrow(foreground, Priority.ALWAYS);

        HBox progressShell = new HBox(launchProgressBar);
        progressShell.setAlignment(Pos.CENTER_LEFT);
        progressShell.setPadding(new Insets(0));
        progressShell.setMinHeight(14);
        progressShell.setPrefHeight(14);
        progressShell.setStyle("-fx-background-color: #000000;");
        HBox.setHgrow(launchProgressBar, Priority.ALWAYS);

        HBox topBar = buildLauncherTopBar(stage);
        VBox overlay = new VBox(10, topBar, foreground, progressShell);
        overlay.setPadding(new Insets(8, 8, 8, 8));

        StackPane root = new StackPane(background, overlay);
        root.setStyle("-fx-font-family: 'Arial';");
        stage.setFullScreen(currentConfig.fullScreen());
        return new Scene(root, uiWidth(), uiHeight(), Color.TRANSPARENT);
    }

    private StackPane buildBackground(Stage stage) {
        Region vignette = new Region();
        vignette.setStyle("-fx-background-color: linear-gradient(to top, rgba(0,0,0,0.44) 0%, rgba(0,0,0,0.08) 58%, rgba(0,0,0,0) 100%);");
        vignette.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        vignette.setMouseTransparent(true);

        Region bgFallback = new Region();
        bgFallback.setStyle("-fx-background-color: linear-gradient(to bottom right, #8ec13b 0%, #659f33 45%, #2b5f1f 100%);");
        bgFallback.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        bgFallback.setMouseTransparent(true);

        ImageView bgImage = new ImageView();
        try {
            Image image = new Image(getClass().getResourceAsStream("/ui/background.png"));
            bgImage.setImage(image);
            bgImage.setPreserveRatio(false);
            bgImage.fitWidthProperty().bind(stage.widthProperty());
            bgImage.fitHeightProperty().bind(stage.heightProperty());
            bgImage.setMouseTransparent(true);
        } catch (Exception ignored) {
        }

        return new StackPane(bgFallback, bgImage, vignette);
    }

    private HBox buildWindowTopBar(Stage stage, String titleText) {
        ImageView topIcon = iconView(18, 18);
        Label title = new Label(titleText);
        title.setStyle("-fx-text-fill: #f2f6f8; -fx-font-size: 12; -fx-font-weight: 700;");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button min = new Button("-");
        styleTopControl(min);
        min.setOnAction(e -> stage.setIconified(true));
        Button close = new Button("X");
        styleTopControl(close);
        close.setStyle("-fx-background-color: rgba(240,86,86,0.85); -fx-text-fill: white; -fx-font-size: 11; -fx-font-weight: 800; -fx-background-radius: 8;");
        close.setOnAction(e -> stage.close());

        HBox bar = new HBox(10, topIcon, title, spacer, min, close);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(8, 10, 8, 10));
        bar.setStyle("-fx-background-color: rgba(5,10,16,0.80); -fx-background-radius: 10;");
        bar.setOnMousePressed(e -> {
            dragOffsetX = e.getSceneX();
            dragOffsetY = e.getSceneY();
        });
        bar.setOnMouseDragged(e -> {
            stage.setX(e.getScreenX() - dragOffsetX);
            stage.setY(e.getScreenY() - dragOffsetY);
        });
        return bar;
    }

    private HBox buildLauncherTopBar(Stage stage) {
        ImageView topIcon = iconView(20, 20);
        Label appTitle = new Label("Aetheris Launcher");
        appTitle.setStyle("-fx-text-fill: #f2f6f8; -fx-font-size: 13; -fx-font-weight: 700;");

        serverAddressLabel = metricLabel("");
        serverStatusLabel = metricLabel("OFFLINE");
        pingLabel = metricLabel("Ping: -- ms");
        playersLabel = metricLabel("Joueurs: --/5000");
        Label sessionLabel = metricLabel("Session: " + (sessionToken.isBlank() ? "Aucune" : "Active"));
        refreshServerTexts();

        Button refreshButton = new Button("Refresh");
        styleTopAction(refreshButton);
        refreshButton.setOnAction(e -> refreshStatusNow());

        Button settingsButton = new Button("Settings");
        styleTopAction(settingsButton);
        settingsButton.setOnAction(e -> stage.setScene(buildSettingsScene(stage)));

        avatarLabel = new Label(initialFor(currentConfig.username()));
        avatarLabel.setPrefSize(26, 26);
        avatarLabel.setAlignment(Pos.CENTER);
        avatarLabel.setStyle("-fx-background-color: #163a70; -fx-text-fill: white; -fx-background-radius: 13; -fx-font-size: 12; -fx-font-weight: 800;");
        applyAvatarFromSkin(avatarLabel, 26);

        accountButton = new Button(currentConfig.username());
        styleTopAction(accountButton);
        accountButton.setOnAction(e -> stage.setScene(buildProfileScene(stage)));

        HBox accountBox = new HBox(6, avatarLabel, accountButton);
        accountBox.setAlignment(Pos.CENTER_LEFT);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button minimizeButton = new Button("-");
        styleTopControl(minimizeButton);
        minimizeButton.setOnAction(e -> stage.setIconified(true));

        Button closeButton = new Button("X");
        styleTopControl(closeButton);
        closeButton.setStyle("-fx-background-color: rgba(240,86,86,0.85); -fx-text-fill: white; -fx-font-size: 11; -fx-font-weight: 800; -fx-background-radius: 8;");
        closeButton.setOnAction(e -> stage.close());

        HBox topBar = new HBox(
                10,
                topIcon,
                appTitle,
                serverAddressLabel,
                serverStatusLabel,
                pingLabel,
                playersLabel,
                sessionLabel,
                refreshButton,
                settingsButton,
                accountBox,
                spacer,
                minimizeButton,
                closeButton
        );
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.setPadding(new Insets(8, 10, 8, 10));
        topBar.setStyle("-fx-background-color: rgba(5,10,16,0.80); -fx-background-radius: 10;");
        topBar.setOnMousePressed(e -> {
            dragOffsetX = e.getSceneX();
            dragOffsetY = e.getSceneY();
        });
        topBar.setOnMouseDragged(e -> {
            stage.setX(e.getScreenX() - dragOffsetX);
            stage.setY(e.getScreenY() - dragOffsetY);
        });
        return topBar;
    }

    private void openAccountDialog() {
        Dialog<String> dialog = new Dialog<>();
        dialog.setTitle("Compte");
        dialog.setHeaderText("Modifier ton pseudo");
        TextField usernameField = new TextField(currentConfig.username());
        dialog.getDialogPane().setContent(usernameField);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.setResultConverter(btn -> btn == ButtonType.OK ? usernameField.getText().trim() : null);
        Optional<String> result = dialog.showAndWait();
        if (result.isEmpty()) {
            return;
        }

        String username = result.get();
        if (username.isBlank()) {
            return;
        }

        currentConfig = currentConfig.withUsername(username);
        configService.save(currentConfig);
        if (avatarLabel != null) {
            avatarLabel.setText(initialFor(username));
        }
        if (accountButton != null) {
            accountButton.setText(username);
        }
    }

    private Scene buildSettingsScene(Stage stage) {
        StackPane background = buildBackground(stage);

        Label title = new Label("Settings");
        title.setStyle("-fx-font-size: 32; -fx-font-weight: 900; -fx-text-fill: #f2f6f8;");

        Label serverSection = sectionLabel("Serveur");
        TextField hostField = settingsField(currentServer.host());
        TextField portField = settingsField(String.valueOf(currentServer.port()));
        GridPane serverGrid = twoColumn("Host", hostField, "Port", portField);

        Label ramSection = sectionLabel("RAM");
        TextField minRamField = settingsField(String.valueOf(currentConfig.minRamMb()));
        TextField maxRamField = settingsField(String.valueOf(currentConfig.maxRamMb()));
        GridPane ramGrid = twoColumn("RAM Min (MB)", minRamField, "RAM Max (MB)", maxRamField);

        Label jvmSection = sectionLabel("JVM / Java");
        TextField javaPathField = settingsField(currentConfig.javaPath());
        TextField gameFolderField = settingsField(currentConfig.gameFolderPath().isBlank() ? resolveGameFolder().toString() : currentConfig.gameFolderPath());
        TextField jvmArgsField = settingsField(currentConfig.jvmArgs());
        Button browseJavaButton = settingsSecondaryButton("Browse Java");
        browseJavaButton.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Selectionner java.exe");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Executable", "*.exe"));
            File file = chooser.showOpenDialog(stage);
            if (file != null) {
                javaPathField.setText(file.getAbsolutePath());
            }
        });
        HBox javaPathRow = new HBox(8, javaPathField, browseJavaButton);
        HBox.setHgrow(javaPathField, Priority.ALWAYS);
        Button browseGameFolderButton = settingsSecondaryButton("Browse Folder");
        browseGameFolderButton.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Selectionner un dossier de jeu");
            File file = chooser.showSaveDialog(stage);
            if (file != null) {
                File folder = file.getParentFile() != null ? file.getParentFile() : file;
                gameFolderField.setText(folder.getAbsolutePath());
            }
        });
        HBox gameFolderRow = new HBox(8, gameFolderField, browseGameFolderButton);
        HBox.setHgrow(gameFolderField, Priority.ALWAYS);
        GridPane jvmGrid = new GridPane();
        jvmGrid.setHgap(10);
        jvmGrid.setVgap(10);
        jvmGrid.add(settingsLabel("Java Path"), 0, 0);
        jvmGrid.add(javaPathRow, 1, 0);
        jvmGrid.add(settingsLabel("Game Folder"), 0, 1);
        jvmGrid.add(gameFolderRow, 1, 1);
        jvmGrid.add(settingsLabel("JVM Args"), 0, 2);
        jvmGrid.add(jvmArgsField, 1, 2);
        GridPane.setHgrow(javaPathRow, Priority.ALWAYS);
        GridPane.setHgrow(gameFolderRow, Priority.ALWAYS);
        GridPane.setHgrow(jvmArgsField, Priority.ALWAYS);

        Label skinSection = sectionLabel("Skin");
        TextField skinPathField = settingsField(currentConfig.skinPath());
        Button browseSkinButton = settingsSecondaryButton("Browse Skin");
        browseSkinButton.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Selectionner un skin");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG", "*.png"));
            File file = chooser.showOpenDialog(stage);
            if (file != null) {
                skinPathField.setText(file.getAbsolutePath());
            }
        });
        HBox skinRow = new HBox(8, skinPathField, browseSkinButton);
        HBox.setHgrow(skinPathField, Priority.ALWAYS);

        Label windowSection = sectionLabel("Window");
        TextField widthField = settingsField(String.valueOf(currentConfig.windowWidth()));
        TextField heightField = settingsField(String.valueOf(currentConfig.windowHeight()));
        CheckBox fullscreenCheck = new CheckBox("Fullscreen");
        fullscreenCheck.setSelected(currentConfig.fullScreen());
        fullscreenCheck.setStyle("-fx-text-fill: #e8f1f5; -fx-font-weight: 700;");
        GridPane windowGrid = twoColumn("Width", widthField, "Height", heightField);

        Label errorLabel = new Label();
        errorLabel.setStyle("-fx-text-fill: #ff7878; -fx-font-size: 12; -fx-font-weight: 700;");
        errorLabel.setManaged(false);
        errorLabel.setVisible(false);

        Button backButton = settingsSecondaryButton("Retour");
        backButton.setOnAction(e -> stage.setScene(buildMainScene(stage)));

        Button saveButton = settingsPrimaryButton("Sauvegarder");
        saveButton.setOnAction(e -> {
            String host = hostField.getText().trim();
            int port = Ints.parseOrDefault(portField.getText(), currentServer.port());
            int minRam = Ints.parseOrDefault(minRamField.getText(), currentConfig.minRamMb());
            int maxRam = Ints.parseOrDefault(maxRamField.getText(), currentConfig.maxRamMb());
            int width = Ints.parseOrDefault(widthField.getText(), currentConfig.windowWidth());
            int height = Ints.parseOrDefault(heightField.getText(), currentConfig.windowHeight());
            String gameFolder = gameFolderField.getText().trim();

            if (host.isBlank()) {
                errorLabel.setText("Host invalide.");
                errorLabel.setManaged(true);
                errorLabel.setVisible(true);
                return;
            }
            if (minRam < 512 || maxRam < 512 || minRam > maxRam) {
                errorLabel.setText("RAM invalide (min >= 512, max >= min).");
                errorLabel.setManaged(true);
                errorLabel.setVisible(true);
                return;
            }
            if (width < 900 || height < 600) {
                errorLabel.setText("Taille fenetre minimale: 900x600.");
                errorLabel.setManaged(true);
                errorLabel.setVisible(true);
                return;
            }
            if (gameFolder.isBlank()) {
                errorLabel.setText("Game Folder invalide.");
                errorLabel.setManaged(true);
                errorLabel.setVisible(true);
                return;
            }

            currentServer = new ServerEntry(currentServer.id(), currentServer.name(), host, port, currentServer.type());
            List<ServerEntry> updatedServers = new ArrayList<>();
            for (ServerEntry server : currentConfig.servers()) {
                if (server.id().equals(currentServer.id())) {
                    updatedServers.add(currentServer);
                } else {
                    updatedServers.add(server);
                }
            }
            if (updatedServers.isEmpty()) {
                updatedServers.add(currentServer);
            }

            currentConfig = new LauncherConfig(
                    currentConfig.username(),
                    currentConfig.selectedServerId(),
                    List.copyOf(updatedServers),
                    minRam,
                    maxRam,
                    jvmArgsField.getText().trim(),
                    javaPathField.getText().trim(),
                    gameFolder,
                    skinPathField.getText().trim(),
                    width,
                    height,
                    fullscreenCheck.isSelected()
            );
            configService.save(currentConfig);
            refreshServerTexts();
            refreshStatusNow();
            applyWindowSettings(stage);
            stage.setScene(buildMainScene(stage));
        });

        HBox footer = new HBox(10, backButton, saveButton);
        footer.setAlignment(Pos.CENTER_RIGHT);

        VBox form = new VBox(
                10,
                title,
                serverSection, serverGrid,
                ramSection, ramGrid,
                jvmSection, jvmGrid,
                skinSection, skinRow,
                windowSection, windowGrid, fullscreenCheck,
                errorLabel,
                footer
        );
        form.setPadding(new Insets(12));
        form.setMaxWidth(560);
        form.setStyle("-fx-background-color: rgba(7,14,22,0.86); -fx-background-radius: 14; -fx-border-color: rgba(255,255,255,0.10); -fx-border-radius: 14;");

        ScrollPane settingsScroll = new ScrollPane(form);
        settingsScroll.setFitToWidth(true);
        settingsScroll.setPannable(true);
        settingsScroll.setMaxWidth(560);
        settingsScroll.setMaxHeight(500);
        settingsScroll.setStyle(
                "-fx-background: transparent; " +
                "-fx-background-color: transparent; " +
                "-fx-border-color: transparent;"
        );

        VBox sidebar = buildSidebar(stage, SidebarSection.SETTINGS);
        HBox body = new HBox(14, sidebar, settingsScroll);
        body.setAlignment(Pos.TOP_LEFT);
        body.setPadding(new Insets(8, 14, 24, 14));

        HBox topBar = buildWindowTopBar(stage, "Aetheris Settings");
        VBox overlay = new VBox(10, topBar, body);
        overlay.setPadding(new Insets(10, 10, 10, 10));
        HBox.setMargin(settingsScroll, new Insets(18, 0, 0, 0));

        StackPane root = new StackPane(background, overlay);
        root.setStyle("-fx-font-family: 'Arial';");
        return new Scene(root, uiWidth(), uiHeight(), Color.TRANSPARENT);
    }

    private Scene buildProfileScene(Stage stage) {
        StackPane background = buildBackground(stage);

        Label title = new Label("Profil");
        title.setStyle("-fx-font-size: 32; -fx-font-weight: 900; -fx-text-fill: #f2f6f8;");

        Label avatarBig = new Label(initialFor(currentConfig.username()));
        avatarBig.setPrefSize(82, 82);
        avatarBig.setAlignment(Pos.CENTER);
        avatarBig.setStyle("-fx-background-color: #163a70; -fx-text-fill: white; -fx-background-radius: 41; -fx-font-size: 30; -fx-font-weight: 900;");
        applyAvatarFromSkin(avatarBig, 82);

        TextField usernameField = settingsField(currentConfig.username());
        Label usernameLabel = settingsLabel("Pseudo");
        Label sessionLabel = settingsLabel("Session: " + (sessionToken.isBlank() ? "Aucune" : "Active"));
        Label errorLabel = new Label();
        errorLabel.setStyle("-fx-text-fill: #ff7878; -fx-font-size: 12; -fx-font-weight: 700;");
        errorLabel.setManaged(false);
        errorLabel.setVisible(false);

        Button backButton = settingsSecondaryButton("Retour");
        backButton.setOnAction(e -> stage.setScene(buildMainScene(stage)));

        Button saveButton = settingsPrimaryButton("Sauvegarder");
        saveButton.setOnAction(e -> {
            String username = usernameField.getText() == null ? "" : usernameField.getText().trim();
            if (username.isBlank()) {
                errorLabel.setText("Pseudo invalide.");
                errorLabel.setManaged(true);
                errorLabel.setVisible(true);
                return;
            }
            currentConfig = currentConfig.withUsername(username);
            configService.save(currentConfig);
            avatarBig.setText(initialFor(username));
            applyAvatarFromSkin(avatarBig, 82);
            if (avatarLabel != null) {
                avatarLabel.setText(initialFor(username));
                applyAvatarFromSkin(avatarLabel, 26);
            }
            if (accountButton != null) {
                accountButton.setText(username);
            }
            stage.setScene(buildMainScene(stage));
        });

        HBox footer = new HBox(10, backButton, saveButton);
        footer.setAlignment(Pos.CENTER_RIGHT);

        VBox form = new VBox(
                12,
                title,
                avatarBig,
                usernameLabel,
                usernameField,
                sessionLabel,
                errorLabel,
                footer
        );
        form.setPadding(new Insets(20));
        form.setMaxWidth(520);
        form.setStyle("-fx-background-color: rgba(7,14,22,0.86); -fx-background-radius: 14; -fx-border-color: rgba(255,255,255,0.10); -fx-border-radius: 14;");

        VBox sidebar = buildSidebar(stage, SidebarSection.PROFILE);
        HBox body = new HBox(14, sidebar, form);
        body.setAlignment(Pos.TOP_LEFT);
        body.setPadding(new Insets(8, 14, 24, 14));
        HBox.setMargin(form, new Insets(18, 0, 0, 0));

        HBox topBar = buildWindowTopBar(stage, "Aetheris Profile");
        VBox overlay = new VBox(10, topBar, body);
        overlay.setPadding(new Insets(10, 10, 10, 10));

        StackPane root = new StackPane(background, overlay);
        root.setStyle("-fx-font-family: 'Arial';");
        return new Scene(root, uiWidth(), uiHeight(), Color.TRANSPARENT);
    }

    private void refreshServerTexts() {
        if (serverTargetLabel != null) {
            serverTargetLabel.setText(currentServer.name() + " - " + currentServer.host() + ":" + currentServer.port());
        }
        if (serverAddressLabel != null) {
            serverAddressLabel.setText(currentServer.host() + ":" + currentServer.port());
        }
    }

    private void startStatusTimeline() {
        stopStatusTimeline();
        statusTimeline = new Timeline(new KeyFrame(Duration.seconds(6), e -> refreshStatusNow()));
        statusTimeline.setCycleCount(Timeline.INDEFINITE);
        statusTimeline.play();
    }

    private void stopStatusTimeline() {
        if (statusTimeline != null) {
            statusTimeline.stop();
            statusTimeline = null;
        }
    }

    private void refreshStatusNow() {
        refreshAccessTokenIfNeeded();
        final String host = currentServer.host();
        final int port = currentServer.port();
        CompletableFuture
                .supplyAsync(() -> minecraftStatusService.query(host, port, 1600))
                .thenAccept(result -> Platform.runLater(() -> applyStatus(result)));
    }

    private void applyStatus(MinecraftStatusService.StatusResult result) {
        if (serverStatusLabel == null || pingLabel == null || playersLabel == null) {
            return;
        }
        if (result.online()) {
            serverStatusLabel.setText("ONLINE");
            serverStatusLabel.setStyle("-fx-text-fill: #5ef08d; -fx-font-size: 11; -fx-font-weight: 800;");
            pingLabel.setText("Ping: " + result.pingMs() + " ms");
            String online = result.onlinePlayers() >= 0 ? String.valueOf(result.onlinePlayers()) : "--";
            String max = result.maxPlayers() >= 0 ? String.valueOf(result.maxPlayers()) : "--";
            playersLabel.setText("Joueurs: " + online + "/" + max);
        } else {
            serverStatusLabel.setText("OFFLINE");
            serverStatusLabel.setStyle("-fx-text-fill: #ff7272; -fx-font-size: 11; -fx-font-weight: 800;");
            pingLabel.setText("Ping: -- ms");
            playersLabel.setText("Joueurs: --/--");
        }
    }

    @Override
    public void stop() {
        stopStatusTimeline();
        authApiServer.stop();
    }

    private void applyWindowSettings(Stage stage) {
        stage.setWidth(uiWidth());
        stage.setHeight(uiHeight());
        stage.setFullScreen(currentConfig.fullScreen());
        stage.centerOnScreen();
    }

    private int uiWidth() {
        int width = currentConfig.windowWidth();
        if (width < 900) {
            return 900;
        }
        return Math.min(width, 3840);
    }

    private int uiHeight() {
        int height = currentConfig.windowHeight();
        if (height < 600) {
            return 600;
        }
        return Math.min(height, 2160);
    }

    private Path resolveGameFolder() {
        String configured = currentConfig == null ? "" : currentConfig.gameFolderPath();
        if (configured != null && !configured.isBlank()) {
            try {
                return Path.of(configured);
            } catch (Exception ignored) {
            }
        }
        return Path.of(LauncherConfig.defaults().gameFolderPath());
    }

    private void refreshAccessTokenIfNeeded() {
        if (refreshToken.isBlank()) {
            return;
        }
        Instant now = Instant.now();
        if (accessTokenExpiresAt.minusSeconds(30).isAfter(now)) {
            return;
        }
        CompletableFuture
                .supplyAsync(() -> authApiClient.refresh(refreshToken))
                .thenAccept(response -> Platform.runLater(() -> {
                    if (response.ok()) {
                        applySession(response);
                    } else {
                        sessionToken = "";
                        refreshToken = "";
                        accessTokenExpiresAt = Instant.EPOCH;
                    }
                }));
    }

    private void applySession(LoginResponse response) {
        sessionToken = response.token();
        refreshToken = response.refreshToken();
        long ttl = response.expiresInSeconds() > 0 ? response.expiresInSeconds() : 60;
        accessTokenExpiresAt = Instant.now().plusSeconds(ttl);
    }

    private void applyAvatarFromSkin(Label label, double size) {
        Image preview = buildSkinFacePreview(currentConfig.skinPath(), (int) Math.max(18, size));
        if (preview == null) {
            label.setGraphic(null);
            return;
        }
        ImageView view = new ImageView(preview);
        double avatarSize = size - 4;
        view.setFitWidth(avatarSize);
        view.setFitHeight(avatarSize);
        view.setPreserveRatio(false);

        Circle clip = new Circle(avatarSize / 2.0, avatarSize / 2.0, avatarSize / 2.0);
        view.setClip(clip);

        StackPane holder = new StackPane(view);
        holder.setPrefSize(avatarSize, avatarSize);
        label.setText("");
        label.setGraphic(holder);
    }

    private Image buildSkinFacePreview(String skinPath, int size) {
        try {
            if (skinPath == null || skinPath.isBlank()) {
                return null;
            }
            File file = new File(skinPath);
            if (!file.exists() || !file.isFile()) {
                return null;
            }

            Image skin = new Image(new FileInputStream(file));
            PixelReader reader = skin.getPixelReader();
            if (reader == null || skin.getWidth() < 64 || skin.getHeight() < 64) {
                return null;
            }

            WritableImage mergedFace = mergedFace(reader, 8, 8, 40, 8);
            Canvas canvas = new Canvas(size, size);
            GraphicsContext gc = canvas.getGraphicsContext2D();
            gc.setImageSmoothing(false);

            double pad = Math.max(1.0, size * 0.06);
            double renderSize = size - 2 * pad;
            gc.drawImage(mergedFace, 0, 0, 8, 8, pad, pad, renderSize, renderSize);

            WritableImage out = new WritableImage(size, size);
            SnapshotParameters params = new SnapshotParameters();
            params.setFill(Color.TRANSPARENT);
            canvas.snapshot(params, out);
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static WritableImage mergedFace(PixelReader reader, int baseX, int baseY, int overlayX, int overlayY) {
        WritableImage out = new WritableImage(8, 8);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                Color base = reader.getColor(baseX + x, baseY + y);
                Color overlay = reader.getColor(overlayX + x, overlayY + y);
                if (overlay.getOpacity() > 0.001) {
                    double a = overlay.getOpacity();
                    double r = overlay.getRed() * a + base.getRed() * (1.0 - a);
                    double g = overlay.getGreen() * a + base.getGreen() * (1.0 - a);
                    double b = overlay.getBlue() * a + base.getBlue() * (1.0 - a);
                    out.getPixelWriter().setColor(x, y, new Color(r, g, b, 1.0));
                } else {
                    out.getPixelWriter().setColor(x, y, base);
                }
            }
        }
        return out;
    }

    private static String initialFor(String username) {
        if (username == null || username.isBlank()) {
            return "P";
        }
        return String.valueOf(Character.toUpperCase(username.charAt(0)));
    }

    private static Label metricLabel(String text) {
        Label label = new Label(text);
        label.setStyle("-fx-text-fill: #dce7ee; -fx-font-size: 11; -fx-font-weight: 700;");
        return label;
    }

    private static Label sectionLabel(String text) {
        Label label = new Label(text);
        label.setStyle("-fx-text-fill: #f2f6f8; -fx-font-size: 15; -fx-font-weight: 900;");
        return label;
    }

    private static Label settingsLabel(String text) {
        Label label = new Label(text);
        label.setStyle("-fx-text-fill: #dce7ee; -fx-font-size: 12; -fx-font-weight: 700;");
        return label;
    }

    private static TextField settingsField(String value) {
        TextField field = new TextField(value);
        field.setStyle("-fx-background-color: rgba(255,255,255,0.12); -fx-text-fill: #f0f6f9; -fx-background-radius: 8;");
        return field;
    }

    private static Button settingsSecondaryButton(String text) {
        Button button = new Button(text);
        button.setCursor(Cursor.HAND);
        button.setStyle("-fx-background-color: rgba(255,255,255,0.16); -fx-text-fill: #f2f6f8; -fx-font-size: 12; -fx-font-weight: 700; -fx-background-radius: 8;");
        return button;
    }

    private static Button settingsPrimaryButton(String text) {
        Button button = new Button(text);
        button.setCursor(Cursor.HAND);
        button.setStyle("-fx-background-color: #163a70; -fx-text-fill: white; -fx-font-size: 12; -fx-font-weight: 800; -fx-background-radius: 8;");
        return button;
    }

    private static GridPane twoColumn(String label1, TextField field1, String label2, TextField field2) {
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.add(settingsLabel(label1), 0, 0);
        grid.add(field1, 1, 0);
        grid.add(settingsLabel(label2), 0, 1);
        grid.add(field2, 1, 1);
        GridPane.setHgrow(field1, Priority.ALWAYS);
        GridPane.setHgrow(field2, Priority.ALWAYS);
        return grid;
    }

    private static void styleTopAction(Button button) {
        button.setCursor(Cursor.HAND);
        button.setStyle("-fx-background-color: rgba(255,255,255,0.14); -fx-text-fill: #f2f6f8; -fx-font-size: 11; -fx-font-weight: 700; -fx-background-radius: 8;");
    }

    private static void styleLoginField(TextField field) {
        field.setPrefHeight(38);
        field.setStyle("-fx-background-color: rgba(255,255,255,0.12); -fx-text-fill: #f0f6f9; -fx-prompt-text-fill: rgba(240,246,249,0.60); -fx-background-radius: 8;");
    }

    private static void stylePrimary(Button button) {
        button.setPrefHeight(38);
        button.setStyle("-fx-background-color: #163a70; -fx-text-fill: white; -fx-font-size: 14; -fx-font-weight: 800; -fx-background-radius: 8; -fx-padding: 0 28 0 28;");
        button.setCursor(Cursor.HAND);
        button.setOnMouseEntered(e -> button.setStyle("-fx-background-color: #204f97; -fx-text-fill: white; -fx-font-size: 14; -fx-font-weight: 800; -fx-background-radius: 8; -fx-padding: 0 28 0 28;"));
        button.setOnMouseExited(e -> button.setStyle("-fx-background-color: #163a70; -fx-text-fill: white; -fx-font-size: 14; -fx-font-weight: 800; -fx-background-radius: 8; -fx-padding: 0 28 0 28;"));
    }

    private static Label playGlyph() {
        Label glyph = new Label("▶");
        glyph.setStyle("-fx-text-fill: white; -fx-font-size: 15; -fx-font-weight: 900;");
        return glyph;
    }

    private VBox buildSidebar(Stage stage, SidebarSection activeSection) {
        ImageView logo = iconView(46, 46);

        Button homeButton = sideBtn("/ui/sidebar/home.png", "H", activeSection == SidebarSection.HOME);
        homeButton.setOnAction(e -> stage.setScene(buildMainScene(stage)));

        Button settingsButton = sideBtn("/ui/sidebar/settings.png", "S", activeSection == SidebarSection.SETTINGS);
        settingsButton.setOnAction(e -> stage.setScene(buildSettingsScene(stage)));

        Button accountButton = sideBtn("/ui/sidebar/account.png", "C", activeSection == SidebarSection.PROFILE);
        accountButton.setOnAction(e -> stage.setScene(buildProfileScene(stage)));

        Button helpButton = sideBtn("/ui/sidebar/help.png", "?", false);
        helpButton.setOnAction(e -> microsoftAuthService.openBrowser(SUPPORT_URL));

        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);

        VBox mid = new VBox(10, homeButton, settingsButton, accountButton);
        mid.setAlignment(Pos.CENTER);
        mid.setPadding(new Insets(10));
        mid.setStyle("-fx-background-color: rgba(8,10,13,0.90); -fx-background-radius: 14; -fx-border-color: rgba(255,255,255,0.08); -fx-border-radius: 14;");

        VBox sidebar = new VBox(12, logo, mid, spacer, helpButton);
        sidebar.setPadding(new Insets(10));
        sidebar.setPrefSize(82, 600);
        sidebar.setAlignment(Pos.TOP_CENTER);
        sidebar.setStyle("-fx-background-color: rgba(0,0,0,0.52); -fx-background-radius: 16; -fx-border-color: rgba(255,255,255,0.06); -fx-border-radius: 16;");
        return sidebar;
    }

    private static Button sideBtn(String iconPath, String fallbackLabel, boolean active) {
        Button button = new Button();
        button.setPrefSize(42, 42);
        String activeStyle = "-fx-background-color: rgba(20,46,92,0.95); -fx-text-fill: #ffffff; -fx-font-size: 13; -fx-font-weight: 800; -fx-background-radius: 12; -fx-border-color: #2f67c0; -fx-border-width: 1.2; -fx-border-radius: 12;";
        String idleStyle = "-fx-background-color: rgba(255,255,255,0.08); -fx-text-fill: #edf2f4; -fx-font-size: 13; -fx-font-weight: 800; -fx-background-radius: 12; -fx-border-color: rgba(255,255,255,0.05); -fx-border-radius: 12;";
        String hoverStyle = "-fx-background-color: rgba(26,58,112,0.86); -fx-text-fill: #ffffff; -fx-font-size: 13; -fx-font-weight: 800; -fx-background-radius: 12; -fx-border-color: #2f67c0; -fx-border-radius: 12;";
        button.setCursor(Cursor.HAND);
        button.setStyle(active ? activeStyle : idleStyle);
        ImageView icon = sidebarIconView(iconPath, 18, 18);
        if (icon != null) {
            button.setGraphic(icon);
            icon.setOpacity(1.0);
        } else {
            button.setText(fallbackLabel);
        }
        if (!active) {
            button.setOnMouseEntered(e -> {
                button.setStyle(hoverStyle);
                if (button.getGraphic() instanceof ImageView iv) {
                    iv.setOpacity(1.0);
                    iv.setFitWidth(18);
                    iv.setFitHeight(18);
                }
            });
            button.setOnMouseExited(e -> {
                button.setStyle(idleStyle);
                if (button.getGraphic() instanceof ImageView iv) {
                    iv.setOpacity(1.0);
                    iv.setFitWidth(18);
                    iv.setFitHeight(18);
                }
            });
        }
        return button;
    }

    private static void styleTopControl(Button button) {
        button.setPrefSize(28, 24);
        button.setCursor(Cursor.HAND);
        button.setStyle("-fx-background-color: rgba(255,255,255,0.16); -fx-text-fill: #f2f6f8; -fx-font-size: 11; -fx-font-weight: 800; -fx-background-radius: 8;");
    }

    private static Region dot(String color) {
        Region r = new Region();
        r.setPrefSize(6, 6);
        r.setStyle("-fx-background-color: " + color + "; -fx-background-radius: 6;");
        return r;
    }

    private static ImageView logoView(double width, double height) {
        ImageView view = new ImageView();
        try {
            Image logo = new Image(LauncherApp.class.getResourceAsStream("/ui/logo.png"));
            view.setImage(logo);
            view.setFitWidth(width);
            view.setFitHeight(height);
            view.setViewport(new Rectangle2D(72, 224, 1410, 457));
            view.setPreserveRatio(true);
        } catch (Exception ignored) {
            view.setFitWidth(width);
            view.setFitHeight(height);
            view.setStyle("-fx-background-color: rgba(255,255,255,0.20);");
        }
        return view;
    }

    private static ImageView iconView(double width, double height) {
        ImageView view = new ImageView();
        try {
            Image icon = new Image(LauncherApp.class.getResourceAsStream("/ui/icon.png"));
            view.setImage(icon);
        } catch (Exception ignored) {
        }
        view.setFitWidth(width);
        view.setFitHeight(height);
        view.setPreserveRatio(false);
        return view;
    }

    private static ImageView sidebarIconView(String resourcePath, double width, double height) {
        try {
            Image image = new Image(LauncherApp.class.getResourceAsStream(resourcePath));
            ImageView view = new ImageView(image);
            view.setFitWidth(width);
            view.setFitHeight(height);
            view.setPreserveRatio(true);
            return view;
        } catch (Exception ignored) {
            return null;
        }
    }

    private LoadingPopup showLoadingPopup(Stage owner, String titleText, String messageText, boolean indeterminate) {
        Stage popup = new Stage(StageStyle.TRANSPARENT);
        if (owner != null) {
            popup.initOwner(owner);
            popup.initModality(Modality.WINDOW_MODAL);
        }

        StackPane backdrop = new StackPane();
        backdrop.setStyle("-fx-background-color: linear-gradient(to bottom, rgba(1,6,10,0.90), rgba(3,10,16,0.84));");

        ImageView logo = logoView(300, 64);
        Region logoGlow = new Region();
        logoGlow.setPrefSize(320, 120);
        logoGlow.setStyle("-fx-background-color: radial-gradient(center 50% 50%, radius 58%, rgba(42,120,255,0.30), rgba(10,30,70,0.08), transparent);");

        Label eyebrow = new Label("INITIALISATION");
        eyebrow.setStyle("-fx-text-fill: rgba(173,205,255,0.95); -fx-font-size: 10; -fx-font-weight: 900; -fx-letter-spacing: 1.4px;");
        Label title = new Label(titleText == null || titleText.isBlank() ? "Aetheris" : titleText);
        title.setStyle("-fx-text-fill: #f3f8ff; -fx-font-size: 28; -fx-font-weight: 900;");

        Label message = new Label(messageText == null ? "" : messageText);
        message.setStyle("-fx-text-fill: rgba(223,236,252,0.95); -fx-font-size: 13; -fx-font-weight: 800;");

        ProgressBar progress = new ProgressBar(indeterminate ? 0.88 : 0);
        progress.setPrefWidth(360);
        progress.setPrefHeight(14);
        progress.setStyle("-fx-accent: linear-gradient(to right, #103064, #1d4f9e); -fx-control-inner-background: #010305; -fx-box-border: rgba(152,184,226,0.35);");

        Region spinner = new Region();
        spinner.setPrefSize(24, 6);
        spinner.setStyle("-fx-background-color: linear-gradient(to right, rgba(71,130,221,0.25), rgba(71,130,221,0.95), rgba(71,130,221,0.25)); -fx-background-radius: 6;");

        Region separator = new Region();
        separator.setPrefSize(370, 1);
        separator.setStyle("-fx-background-color: linear-gradient(to right, transparent, rgba(188,212,247,0.42), transparent);");

        StackPane logoStack = new StackPane(logoGlow, logo);
        VBox card = new VBox(11, logoStack, eyebrow, title, separator, message, progress, spinner);
        card.setAlignment(Pos.CENTER);
        card.setPadding(new Insets(24, 26, 22, 26));
        card.setMaxWidth(450);
        card.setStyle("-fx-background-color: linear-gradient(to bottom, rgba(9,18,30,0.97), rgba(3,8,15,0.97)); -fx-background-radius: 18; -fx-border-color: rgba(120,165,228,0.42); -fx-border-radius: 18; -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.55), 28, 0.20, 0, 10);");

        backdrop.getChildren().add(card);
        Scene scene = new Scene(backdrop, 460, 300, Color.TRANSPARENT);
        popup.setScene(scene);
        popup.setAlwaysOnTop(true);

        ScaleTransition logoPulse = new ScaleTransition(Duration.seconds(1.15), logo);
        logoPulse.setFromX(1.0);
        logoPulse.setFromY(1.0);
        logoPulse.setToX(1.045);
        logoPulse.setToY(1.045);
        logoPulse.setAutoReverse(true);
        logoPulse.setCycleCount(Timeline.INDEFINITE);
        logoPulse.play();

        ScaleTransition glowPulse = new ScaleTransition(Duration.seconds(1.5), logoGlow);
        glowPulse.setFromX(0.94);
        glowPulse.setFromY(0.94);
        glowPulse.setToX(1.08);
        glowPulse.setToY(1.08);
        glowPulse.setAutoReverse(true);
        glowPulse.setCycleCount(Timeline.INDEFINITE);
        glowPulse.play();

        FadeTransition cardIn = new FadeTransition(Duration.millis(420), card);
        cardIn.setFromValue(0.0);
        cardIn.setToValue(1.0);
        cardIn.play();

        popup.show();
        popup.centerOnScreen();
        popup.toFront();
        return new LoadingPopup(popup, message, progress, logoPulse, glowPulse);
    }

    private static final class LoadingPopup {
        private final Stage stage;
        private final Label messageLabel;
        private final ProgressBar progressBar;
        private final ScaleTransition logoPulse;
        private final ScaleTransition glowPulse;
        private String messageBase;

        private LoadingPopup(
                Stage stage,
                Label messageLabel,
                ProgressBar progressBar,
                ScaleTransition logoPulse,
                ScaleTransition glowPulse
        ) {
            this.stage = stage;
            this.messageLabel = messageLabel;
            this.progressBar = progressBar;
            this.logoPulse = logoPulse;
            this.glowPulse = glowPulse;
            this.messageBase = messageLabel == null ? "" : messageLabel.getText();
        }

        private void setMessage(String message) {
            if (messageLabel != null && message != null && !message.isBlank()) {
                messageBase = message;
                messageLabel.setUserData(messageBase);
                messageLabel.setText(messageBase);
            }
        }

        private void setProgress(double progress) {
            if (progressBar == null) {
                return;
            }
            if (progress < 0) {
                progressBar.setProgress(0.88);
                return;
            }
            progressBar.setProgress(Math.max(0.0, Math.min(1.0, progress)));
        }

        private void close() {
            if (logoPulse != null) {
                logoPulse.stop();
            }
            if (glowPulse != null) {
                glowPulse.stop();
            }
            if (stage != null && stage.isShowing()) {
                stage.close();
            }
        }
    }

    private static void showInfo(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    private static void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }
}
