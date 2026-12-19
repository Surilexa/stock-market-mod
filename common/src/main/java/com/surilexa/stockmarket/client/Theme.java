package com.surilexa.stockmarket.client;

/**
 * Colors for the Computer, in three styles the player picks in Settings: a Windows XP-like look
 * (blue title bars, green Apps button, hillside wallpaper, dark app windows), Dark and Light.
 * Screens read the fields below while drawing, so a change shows on the next frame.
 *
 * <p>The Phone always draws with {@link Style#XP} (see {@link #use}), since it isn't part of the
 * Computer.
 */
public final class Theme {
    public enum Style {
        XP("Windows XP", "Blue title bars, a green Apps button and a hillside"),
        DARK("Dark", "Dark windows and taskbar under a night sky"),
        LIGHT("Light", "Light windows and taskbar under a pale sky");

        public final String label;
        public final String about;

        Style(String label, String about) {
            this.label = label;
            this.about = about;
        }
    }

    // App windows
    public static int BODY, BORDER, TEXT, LABEL, DIM, HOVER, SELECTED, ACCENT, GOLD, GREEN, RED;
    /** A box drawn on the window body (the chart in the ticket), and the same box under the mouse. */
    public static int PANEL, PANEL_HOT;
    public static int TRACK, THUMB, THUMB_HOT;
    /** Buttons and text boxes in Dark and Light (the Windows XP style uses Minecraft's own). */
    public static int BUTTON_FACE, BUTTON_FACE_HOT, BUTTON_OFF, BUTTON_LINE, FIELD, FIELD_LINE;
    /** Whether text gets Minecraft's drop shadow. Off for Light, where it would look smudged. */
    public static boolean SHADOW;

    // Charts
    public static int GRID, DASH, CHART_LABEL, CROSSHAIR, DOT, TAB_ON, TAB_ON_TEXT, TAB_HOVER, TAB_IDLE;

    // Menus and small windows that float over an app
    public static int POPUP_BG, POPUP_BORDER, POPUP_TITLE, POPUP_TITLE_TEXT, MENU_CURRENT, MENU_HOVER, NOTE, GRIP, GRIP_HOT,
            CLOSE_HOT, CLOSE_GLYPH;

    // Desktop
    public static int SKY_TOP, SKY_BOTTOM, CLOUD, HILL_FAR, HILL_FAR_TOP, HILL_NEAR, HILL_NEAR_TOP, ICON_TEXT, ICON_HOVER,
            ICON_HOVER_LINE, CARD_EDGE, CARD_BG;
    /** Stars in the sky (Dark only). */
    public static boolean STARS;

    // Taskbar
    public static int BAR_TOP, BAR_BOTTOM, BAR_EDGE, BAR_TEXT, START_TOP, START_BOTTOM, START_HOT, START_EDGE, START_TEXT,
            APP_ON, APP_ON_EDGE, APP_HOT, APP_IDLE, APP_IDLE_EDGE, TRAY_TOP, TRAY_BOTTOM, TRAY_EDGE;

    // Window frames
    public static int FRAME, TITLE_TOP, TITLE_BOTTOM, TITLE_SHINE, TITLE_TEXT, BUTTON_EDGE, BUTTON, BUTTON_HOT, CLOSE, CLOSE_BUTTON_HOT,
            BUTTON_GLYPH;

    private static Style style;

    static {
        use(Style.XP);
    }

    private Theme() {}

    public static Style style() {
        return style;
    }

    /** Switches every color to {@code next}. Returns the style that was in use, so it can be put back. */
    public static Style use(Style next) {
        Style before = style;
        if (next == style) return before;
        style = next;
        switch (next) {
            case XP -> xp();
            case DARK -> dark();
            case LIGHT -> light();
        }
        return before;
    }

    /** The style the player picked in Settings. Called when a Computer screen draws. */
    public static void useComputer() {
        use(ComputerSettings.theme());
    }

    private static void xp() {
        BODY = 0xFF101418; BORDER = 0xFF3A4450; TEXT = 0xFFFFFFFF; LABEL = 0xFFA0A8B0; DIM = 0xFF6A727C;
        HOVER = 0x40FFFFFF; SELECTED = 0x6050A0FF; ACCENT = 0xFF66DDFF; GOLD = 0xFFFFCC44; GREEN = 0xFF55DD77; RED = 0xFFFF5566;
        PANEL = 0x20FFFFFF; PANEL_HOT = 0x30FFFFFF; TRACK = 0x18FFFFFF; THUMB = 0xFF5A6878; THUMB_HOT = 0xFF9AAABE;
        BUTTON_FACE = 0xFF3A4450; BUTTON_FACE_HOT = 0xFF4A5868; BUTTON_OFF = 0xFF262C34; BUTTON_LINE = 0xFF5A6878;
        FIELD = 0xFF000000; FIELD_LINE = 0xFFA0A0A0;
        SHADOW = true;

        GRID = 0x22FFFFFF; DASH = 0xFF6A727C; CHART_LABEL = 0xFF8A929C; CROSSHAIR = 0x80FFFFFF; DOT = 0xFFFFFFFF;
        TAB_ON = 0xFF3A6EA5; TAB_ON_TEXT = 0xFFFFFFFF; TAB_HOVER = 0x40FFFFFF; TAB_IDLE = 0x20FFFFFF;

        POPUP_BG = 0xF8121619; POPUP_BORDER = 0xFF5A6878; POPUP_TITLE = 0xFF26303A; POPUP_TITLE_TEXT = 0xFFFFCC44;
        MENU_CURRENT = 0x6050A0FF; MENU_HOVER = 0x40FFFFFF; NOTE = 0xFF8A949E; GRIP = 0xFF8A949E; GRIP_HOT = 0xFFFFFFFF;
        CLOSE_HOT = 0xFFB03040; CLOSE_GLYPH = 0xFFC0C8D0;

        SKY_TOP = 0xFF3A82E6; SKY_BOTTOM = 0xFFB4DAFF; CLOUD = 0xEEFFFFFF;
        HILL_FAR = 0xFF7DB86A; HILL_FAR_TOP = 0xFF96CC80; HILL_NEAR = 0xFF3F8F2F; HILL_NEAR_TOP = 0xFF6CC24A;
        ICON_TEXT = 0xFFFFFFFF; ICON_HOVER = 0x504080FF; ICON_HOVER_LINE = 0x90A8C8FF; CARD_EDGE = 0x80102040; CARD_BG = 0xC0101C2C;
        STARS = false;

        BAR_TOP = 0xFF3C80E6; BAR_BOTTOM = 0xFF1D50BE; BAR_EDGE = 0xFF86B8FF; BAR_TEXT = 0xFFFFFFFF;
        START_TOP = 0xFF45A845; START_BOTTOM = 0xFF2A7A2A; START_HOT = 0xFF5BBF5B; START_EDGE = 0xFF1E5A1E; START_TEXT = 0xFFFFFFFF;
        APP_ON = 0xFF1B4AA6; APP_ON_EDGE = 0xFF143A82; APP_HOT = 0xFF5A96F0; APP_IDLE = 0xFF3D7CE0; APP_IDLE_EDGE = 0xFF86B8FF;
        TRAY_TOP = 0xFF2B97F0; TRAY_BOTTOM = 0xFF1874D6; TRAY_EDGE = 0xFF15509E;

        FRAME = 0xFF14357F; TITLE_TOP = 0xFF3A7BE8; TITLE_BOTTOM = 0xFF1C4FBF; TITLE_SHINE = 0xFF7FB2FF; TITLE_TEXT = 0xFFFFFFFF;
        BUTTON_EDGE = 0xFFE6EEFF; BUTTON = 0xFF3B76DE; BUTTON_HOT = 0xFF5A96F0; CLOSE = 0xFFD9472B; CLOSE_BUTTON_HOT = 0xFFF0634A;
        BUTTON_GLYPH = 0xFFFFFFFF;
    }

    private static void dark() {
        BODY = 0xFF0D1117; BORDER = 0xFF30363D; TEXT = 0xFFE6EDF3; LABEL = 0xFF9DA7B3; DIM = 0xFF6E7681;
        HOVER = 0x22FFFFFF; SELECTED = 0x60388BFD; ACCENT = 0xFF58A6FF; GOLD = 0xFFE3B341; GREEN = 0xFF3FB950; RED = 0xFFF85149;
        PANEL = 0xFF161B22; PANEL_HOT = 0xFF1C2330; TRACK = 0xFF161B22; THUMB = 0xFF484F58; THUMB_HOT = 0xFF8B949E;
        BUTTON_FACE = 0xFF21262D; BUTTON_FACE_HOT = 0xFF30363D; BUTTON_OFF = 0xFF161B22; BUTTON_LINE = 0xFF363C44;
        FIELD = 0xFF010409; FIELD_LINE = 0xFF3D444D;
        SHADOW = false;

        GRID = 0x1EFFFFFF; DASH = 0xFF6E7681; CHART_LABEL = 0xFF8B949E; CROSSHAIR = 0x70FFFFFF; DOT = 0xFFFFFFFF;
        TAB_ON = 0xFF1F6FEB; TAB_ON_TEXT = 0xFFFFFFFF; TAB_HOVER = 0x30FFFFFF; TAB_IDLE = 0xFF161B22;

        POPUP_BG = 0xFA161B22; POPUP_BORDER = 0xFF3D444D; POPUP_TITLE = 0xFF21262D; POPUP_TITLE_TEXT = 0xFFE6EDF3;
        MENU_CURRENT = 0x601F6FEB; MENU_HOVER = 0x22FFFFFF; NOTE = 0xFF8B949E; GRIP = 0xFF6E7681; GRIP_HOT = 0xFFFFFFFF;
        CLOSE_HOT = 0xFFDA3633; CLOSE_GLYPH = 0xFFC9D1D9;

        SKY_TOP = 0xFF04060C; SKY_BOTTOM = 0xFF1B2342; CLOUD = 0x14FFFFFF;
        HILL_FAR = 0xFF151D33; HILL_FAR_TOP = 0xFF202B48; HILL_NEAR = 0xFF0A101D; HILL_NEAR_TOP = 0xFF152036;
        ICON_TEXT = 0xFFE6EDF3; ICON_HOVER = 0x30FFFFFF; ICON_HOVER_LINE = 0x60FFFFFF; CARD_EDGE = 0xFF30363D; CARD_BG = 0xF0161B22;
        STARS = true;

        BAR_TOP = 0xFF1C2128; BAR_BOTTOM = 0xFF0D1117; BAR_EDGE = 0xFF30363D; BAR_TEXT = 0xFFE6EDF3;
        START_TOP = 0xFF2EA043; START_BOTTOM = 0xFF196C2E; START_HOT = 0xFF3FB950; START_EDGE = 0xFF0F3D1D; START_TEXT = 0xFFFFFFFF;
        APP_ON = 0xFF30363D; APP_ON_EDGE = 0xFF58A6FF; APP_HOT = 0xFF262C36; APP_IDLE = 0xFF161B22; APP_IDLE_EDGE = 0xFF21262D;
        TRAY_TOP = 0xFF161B22; TRAY_BOTTOM = 0xFF0D1117; TRAY_EDGE = 0xFF30363D;

        FRAME = 0xFF3D444D; TITLE_TOP = 0xFF22272E; TITLE_BOTTOM = 0xFF161B22; TITLE_SHINE = 0xFF30363D; TITLE_TEXT = 0xFFE6EDF3;
        BUTTON_EDGE = 0xFF3D444D; BUTTON = 0xFF21262D; BUTTON_HOT = 0xFF30363D; CLOSE = 0xFF21262D; CLOSE_BUTTON_HOT = 0xFFDA3633;
        BUTTON_GLYPH = 0xFFC9D1D9;
    }

    private static void light() {
        BODY = 0xFFFFFFFF; BORDER = 0xFFD0D7DE; TEXT = 0xFF1F2328; LABEL = 0xFF59636E; DIM = 0xFF8C959F;
        HOVER = 0x1A000000; SELECTED = 0x400969DA; ACCENT = 0xFF0969DA; GOLD = 0xFF9A6700; GREEN = 0xFF1A7F37; RED = 0xFFCF222E;
        PANEL = 0xFFF6F8FA; PANEL_HOT = 0xFFEAEEF2; TRACK = 0xFFEAEEF2; THUMB = 0xFFAFB8C1; THUMB_HOT = 0xFF6E7781;
        BUTTON_FACE = 0xFFF6F8FA; BUTTON_FACE_HOT = 0xFFE6EAEF; BUTTON_OFF = 0xFFF6F8FA; BUTTON_LINE = 0xFFD0D7DE;
        FIELD = 0xFFFFFFFF; FIELD_LINE = 0xFFB8C1CA;
        SHADOW = false;

        GRID = 0x18000000; DASH = 0xFF8C959F; CHART_LABEL = 0xFF59636E; CROSSHAIR = 0x60000000; DOT = 0xFF1F2328;
        TAB_ON = 0xFF0969DA; TAB_ON_TEXT = 0xFFFFFFFF; TAB_HOVER = 0x18000000; TAB_IDLE = 0xFFEAEEF2;

        POPUP_BG = 0xFCFFFFFF; POPUP_BORDER = 0xFFD0D7DE; POPUP_TITLE = 0xFFF6F8FA; POPUP_TITLE_TEXT = 0xFF1F2328;
        MENU_CURRENT = 0x330969DA; MENU_HOVER = 0x260969DA; NOTE = 0xFF6E7781; GRIP = 0xFF8C959F; GRIP_HOT = 0xFF1F2328;
        CLOSE_HOT = 0xFFCF222E; CLOSE_GLYPH = 0xFF57606A;

        SKY_TOP = 0xFFBFD9FF; SKY_BOTTOM = 0xFFF2F7FF; CLOUD = 0xFFFFFFFF;
        HILL_FAR = 0xFFC2DCC6; HILL_FAR_TOP = 0xFFD6E9D8; HILL_NEAR = 0xFF9FC8A5; HILL_NEAR_TOP = 0xFFBADBBE;
        ICON_TEXT = 0xFF1F2328; ICON_HOVER = 0x300969DA; ICON_HOVER_LINE = 0x800969DA; CARD_EDGE = 0xFFD0D7DE; CARD_BG = 0xF8FFFFFF;
        STARS = false;

        BAR_TOP = 0xFFFFFFFF; BAR_BOTTOM = 0xFFEEF1F4; BAR_EDGE = 0xFFD0D7DE; BAR_TEXT = 0xFF1F2328;
        START_TOP = 0xFF2DA44E; START_BOTTOM = 0xFF1A7F37; START_HOT = 0xFF3FB950; START_EDGE = 0xFF116329; START_TEXT = 0xFFFFFFFF;
        APP_ON = 0xFFDDF4FF; APP_ON_EDGE = 0xFF0969DA; APP_HOT = 0xFFEAEEF2; APP_IDLE = 0xFFF6F8FA; APP_IDLE_EDGE = 0xFFF6F8FA;
        TRAY_TOP = 0xFFF6F8FA; TRAY_BOTTOM = 0xFFEEF1F4; TRAY_EDGE = 0xFFD0D7DE;

        FRAME = 0xFFC4CCD4; TITLE_TOP = 0xFFF6F8FA; TITLE_BOTTOM = 0xFFEAEEF2; TITLE_SHINE = 0xFFFFFFFF; TITLE_TEXT = 0xFF1F2328;
        BUTTON_EDGE = 0xFFD0D7DE; BUTTON = 0xFFF6F8FA; BUTTON_HOT = 0xFFE6EAEF; CLOSE = 0xFFF6F8FA; CLOSE_BUTTON_HOT = 0xFFCF222E;
        BUTTON_GLYPH = 0xFF57606A;
    }
}
