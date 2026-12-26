package cn.xm1221.AlmightlyStaff.gui.ide.host;

import at.petrak.hexcasting.api.casting.math.HexPattern;
import cn.xm1221.AlmightlyStaff.spell.PatternRef;
import cn.xm1221.AlmightlyStaff.spell.StaffHex;
import dev.architectury.platform.Platform;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Abandoned Greatwork（AGW）软依赖隔离桥：通过反射接入「问天」演示子界面与玩家笔记（书页）子界面，
 * 确保未安装 {@code abadoned_greatwork} 时无编译/运行期类加载风险。
 */
public final class AgwHostBridge {
    public static final String MOD_ID = "abadoned_greatwork";
    public static final ResourceLocation TIANWEN_ID = new ResourceLocation(MOD_ID, "tianwen");
    public static final ResourceLocation NOTES_ID = new ResourceLocation(MOD_ID, "notes");

    private static final String API_CLASS = "cn.xm1221.abadoned_greatwork.api.tianwen.TianwenApi";
    private static final String PONDER_INDEX_CLASS = "cn.xm1221.abadoned_greatwork.client.ponder.HexPonderIndexScreen";
    private static final String PONDER_SCREEN_CLASS = "cn.xm1221.abadoned_greatwork.client.ponder.HexPonderScreen";
    private static final String NOTES_PKG = "cn.xm1221.abadoned_greatwork.client.notes.";
    private static final String NOTE_LIBRARY_CLASS = "cn.xm1221.abadoned_greatwork.client.notes.screen.NoteLibraryScreen";
    private static final String NOTE_EDITOR_CLASS = "cn.xm1221.abadoned_greatwork.client.notes.screen.NoteEditorScreen";
    private static final String NOTE_PREVIEW_SUFFIX = "PreviewBookEntryScreen";

    private AgwHostBridge() {
    }

    public static boolean isAvailable() {
        return Platform.isModLoaded(MOD_ID);
    }

    @Nullable
    public static Screen openTianwenCaptured() {
        if (!isAvailable()) return null;
        return EmbeddedScreenHost.captureScreen(() -> {
            try {
                Class<?> api = Class.forName(API_CLASS);
                Method m = api.getMethod("openIndex", Screen.class);
                m.invoke(null, new Object[]{null});
            } catch (Throwable ignored) {
            }
        });
    }

    @Nullable
    public static Screen openTianwenPatternCaptured(HexPattern pattern) {
        if (!isAvailable() || pattern == null) return null;
        return EmbeddedScreenHost.captureScreen(() -> {
            try {
                Class<?> api = Class.forName(API_CLASS);
                Method m = api.getMethod("openIndexWithPattern", HexPattern.class, ResourceLocation.class, Screen.class);
                m.invoke(null, pattern, null, null);
            } catch (Throwable t) {
                // 兼容旧版 AGW（未提供 openIndexWithPattern）时回退到目录页
                try {
                    Class<?> api = Class.forName(API_CLASS);
                    Method m = api.getMethod("openIndex", Screen.class);
                    m.invoke(null, new Object[]{null});
                } catch (Throwable ignored) {
                }
            }
        });
    }

    @Nullable
    public static Screen openNotesCaptured() {
        if (!isAvailable()) return null;
        return EmbeddedScreenHost.captureScreen(() -> {
            try {
                Class<?> api = Class.forName(API_CLASS);
                Method m = api.getMethod("openNotesLibrary");
                m.invoke(null);
            } catch (Throwable t) {
                // 兼容旧版 AGW：直接实例化 NoteLibraryScreen
                try {
                    Class<?> cls = Class.forName("cn.xm1221.abadoned_greatwork.client.notes.screen.NoteLibraryScreen");
                    Screen scr = (Screen) cls.getDeclaredConstructor().newInstance();
                    net.minecraft.client.Minecraft.getInstance().setScreen(scr);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static boolean isTianwenScreen(@Nullable Screen screen) {
        if (screen == null) return false;
        String name = screen.getClass().getName();
        return PONDER_INDEX_CLASS.equals(name) || PONDER_SCREEN_CLASS.equals(name);
    }

    public static boolean isNoteScreen(@Nullable Screen screen) {
        if (screen == null) return false;
        return screen.getClass().getName().startsWith(NOTES_PKG);
    }

    public static boolean isNoteLibraryScreen(@Nullable Screen screen) {
        return screen != null && NOTE_LIBRARY_CLASS.equals(screen.getClass().getName());
    }

    public static boolean isNoteEditorScreen(@Nullable Screen screen) {
        return screen != null && NOTE_EDITOR_CLASS.equals(screen.getClass().getName());
    }

    public static boolean isNotePreviewScreen(@Nullable Screen screen) {
        return screen != null && screen.getClass().getName().endsWith(NOTE_PREVIEW_SUFFIX);
    }

    /** 直接捕获一份预填好标题与 Iota 展示页的 AGW 笔记编辑器界面。 */
    @Nullable
    public static Screen openNewNoteWithIotasCaptured(String title, List<CompoundTag> iotas) {
        if (!isAvailable() || iotas == null || iotas.isEmpty()) return null;
        return EmbeddedScreenHost.captureScreen(() -> {
            try {
                Class<?> api = Class.forName(API_CLASS);
                Method m = api.getMethod("openNewNoteWithIotas", String.class, List.class);
                m.invoke(null, title == null ? "" : title, iotas);
            } catch (Throwable ignored) {
            }
        });
    }

    /** 在已打开的 AGW 笔记库界面上从当前法术页直接新建笔记草稿（会触发切换到 NoteEditorScreen）。 */
    public static boolean createNewNoteFromLibrary(@Nullable Screen screen, String title, List<CompoundTag> iotas) {
        if (!isAvailable() || !isNoteLibraryScreen(screen) || iotas == null || iotas.isEmpty()) {
            return false;
        }
        try {
            Method m = screen.getClass().getMethod("openNewNoteWithIotas", String.class, List.class);
            Object res = m.invoke(screen, title == null ? "" : title, iotas);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int minInitWidth(@Nullable Screen screen) {
        if (isNoteScreen(screen)) return 404;
        if (isTianwenScreen(screen)) return 320;
        return 280;
    }

    public static int minInitHeight(@Nullable Screen screen) {
        if (isNoteScreen(screen)) return 240;
        if (isTianwenScreen(screen)) return 210;
        return 192;
    }

    /** 从正在播放的「问天」界面提取当前步骤展示的图案。 */
    @Nullable
    public static PatternRef extractTianwenPattern(@Nullable Screen screen) {
        if (screen == null || !isAvailable() || !PONDER_SCREEN_CLASS.equals(screen.getClass().getName())) {
            return null;
        }
        try {
            Method m = screen.getClass().getMethod("currentDisplayPattern");
            Object res = m.invoke(screen);
            if (res instanceof HexPattern pat) {
                return StaffHex.refFor(pat);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 从 AGW 笔记编辑器当前页（或笔记库当前选中条目）提取可插入万法之杖的原始 Iota NBT 列表。 */
    public static List<CompoundTag> extractCurrentNoteIotas(@Nullable Screen screen) {
        if (screen == null || !isAvailable()) {
            return List.of();
        }
        String cls = screen.getClass().getName();
        String methodName = null;
        if (NOTE_EDITOR_CLASS.equals(cls)) {
            methodName = "extractCurrentPageIotaTags";
        } else if (NOTE_LIBRARY_CLASS.equals(cls)) {
            methodName = "extractSelectedEntryIotaTags";
        }
        if (methodName == null) return List.of();
        try {
            Method m = screen.getClass().getMethod(methodName);
            Object res = m.invoke(screen);
            if (res instanceof List<?> raw && !raw.isEmpty()) {
                List<CompoundTag> out = new ArrayList<>(raw.size());
                for (Object o : raw) {
                    if (o instanceof CompoundTag tag) {
                        out.add(tag.copy());
                    }
                }
                return out;
            }
        } catch (Throwable ignored) {
        }
        return List.of();
    }

    /** 判断 AGW 笔记编辑器当前页是否支持导入 Iota 展示内容。 */
    public static boolean canImportIotasToNote(@Nullable Screen screen) {
        if (screen == null || !isAvailable() || !NOTE_EDITOR_CLASS.equals(screen.getClass().getName())) {
            return false;
        }
        try {
            Method m = screen.getClass().getMethod("canImportIotaTagsToCurrentPage");
            Object res = m.invoke(screen);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 将一组原始 Iota NBT 导入到 AGW 笔记编辑器当前 Iota 展示页。 */
    public static boolean importIotasToNote(@Nullable Screen screen, List<CompoundTag> tags) {
        if (screen == null || !isAvailable() || tags == null || tags.isEmpty()
            || !NOTE_EDITOR_CLASS.equals(screen.getClass().getName())) {
            return false;
        }
        try {
            Method m = screen.getClass().getMethod("importIotaTagsToCurrentPage", List.class);
            Object res = m.invoke(screen, tags);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
