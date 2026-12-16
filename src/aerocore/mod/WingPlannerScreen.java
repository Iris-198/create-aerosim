// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.PlannerLayout;
import aerocore.WingFit;
import aerocore.WingPartition;
import aerocore.WingProfile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;

public final class WingPlannerScreen extends Screen {
   private WingDirectoryPayloads.State directory;
   private List<WingDirectory.Visible> directoryRows=List.of();
   private List<WingDirectory.Visible> visibleDirectory = List.of();
   private final List<PlannerToolbarButton> toolbarButtons = new ArrayList<>();
   private final Map<UUID, PlannerPayloads.WingRow> wingsById = new HashMap<>();
   private final Set<UUID> directoryParents = new HashSet<>();
   private WingDirectory.Row pressedRow;
   private double rowPressX, rowPressY;
   private long dragRevision;
   private boolean draggingRow;
   private int scrollDelay;
   private record Drop(int operation, UUID target, int y, int indent) {}
   private final List<Button> tabs = new ArrayList<>();
   private Button previousTabPage, nextTabPage;
   private static final int TABS_PER_PAGE = 6, TAB_WIDTH = 43, TAB_GAP = 3, TAB_Y = 6, PAGE_BUTTON_WIDTH = 17;
   private static final int TOOLBAR_COLUMNS = 7, TOOLBAR_GAP = 1, ROW_RIGHT = 130;
   private static final int ROW_LEFT = ROW_RIGHT - TOOLBAR_COLUMNS * PlannerToolbarButton.WIDTH - (TOOLBAR_COLUMNS - 1) * TOOLBAR_GAP;
   private static final int CANVAS_LEFT = ROW_LEFT - 8;
   private static final PlannerLayout.Rect DIRECTORY_PANEL =
      new PlannerLayout.Rect(ROW_LEFT - 2, 26, ROW_RIGHT - ROW_LEFT + 4, PlannerLayout.PANEL_BOTTOM - 26);
   private static final int LIST_TOP = 84, ROW_HEIGHT = 18;
   private static final int VISIBLE_ROWS = (PlannerLayout.PANEL_BOTTOM - LIST_TOP - 12) / ROW_HEIGHT;
   private static final int OPTION_LEFT = 429, OPTION_WIDTH = 133;
   private static final int CONTROL_Y = 114, COARSE_HEADING_Y = 134, FLIPS_Y = 150, COARSE_Y = 168;
   private static final int FINE_HEADING_Y = 188, FINE_Y = 200, FINE_ROW_HEIGHT = 14;
   private static final int OPTIONS_SWITCH_Y = 256, DISPLAY_HEADING_Y = 280, DISPLAY_Y = 293;
   private static final int MEASURE_LINES_Y = 230, MEASURE_ROW_HEIGHT = 10;
   private static final int MEASURE_ROWS = (PlannerLayout.PANEL_BOTTOM - MEASURE_LINES_Y - 4) / MEASURE_ROW_HEIGHT;
   private static final int FOOTER_Y = PlannerLayout.PANEL_BOTTOM + 7;
   private Button addFolder, deleteFolder;
   private UUID selectedNode, mergeTarget;
   private boolean groupSelected;
   private UUID namingFolder;
   private boolean namingGroup;
   private final List<Button> fineControls = new ArrayList<>();
   private final List<Button> profiles = new ArrayList<>();
   private final List<Button> positionControls = new ArrayList<>();
   private Button inheritProfile;
   private Button gridButton;
   private Button previewMode;
   private final WingPreviewWidget orbitPreview = new WingPreviewWidget();
   private WingPreviewPayload.Key previewRequest;
   private PlannerRotorPitch rotorPitch;
   private RotorWingPlan.View rotorGeometry;
   private Object previewSelection;
   private int previewSerial;
   private boolean preview3d;
   private boolean orbitDrag;
   private boolean showBlocks = true;
   private Button pick;
   private Button rename;
   private Button confirm;
   private Button remove;
   private Button unbind;
   private Button refit;
   private Button symmetric;
   private Button control;
   private Button inspect;
   private Button recordsButton;
   private Button outlineButton;
   private Button axesButton;
   private Button curveButton;
   private Button saveName;
   private Button cancelName;
   private Button splitButton;
   private Button mergeButton;
   private Button undoButton;
   private Button redoButton;
   private Button partsButton;
   private Button resetParts;
   private final LinkedHashSet<UUID> selectedParts = new LinkedHashSet<>();
   private boolean showParts = true;
   private boolean splitting;
   private double[] cutStart;
   private long partitionRevision = Long.MIN_VALUE;
   private WingPlannerScreen.PreviewMap previewMap;
   private EditBox nameField;
   private boolean fitOptions;
   private boolean showQuarter = true;
   private Button fitButton;
   private Button quarterButton;
   private final List<Button> fitControls = new ArrayList<>();
   private boolean cellOptions;
   private Button cellButton, previousCell, nextCell;
   private final List<Button> frameFlips = new ArrayList<>();
   private final List<Button> coarseControls = new ArrayList<>();
   private final List<Button> cellControls = new ArrayList<>();
   private PlannerPayloads.View previewView;
   private Object previewKey;
   private double[][] previewEdges = new double[0][];
   private final List<int[]> previewRuns = new ArrayList<>();
   private long previewBuilds;
   private double spanMin;
   private double spanMax;
   private double chordMin;
   private double chordMax;
   private int tabPage;
   private int wingScroll;
   private int recordScroll;
   private int measureScroll;
   private UUID lastShip;
   private UUID lastWing;
   private UUID namingWing;
   private long namingRevision;
   private boolean naming;
   private boolean records;
   private boolean showOutline = true;
   private boolean showAxes = true;
   private boolean showCurve = true;
   private PlannerLayout.Viewport viewport;
   private static final int BG = -182836435;
   private static final int PANEL = -15261398;
   private static final int BORDER = -13350568;
   private static final int TEXT = -2365458;
   private static final int MUTED = -7362632;
   private static final int CYAN = -11478297;
   private final int request;
   private PlannerPayloads.View view;

   public WingPlannerScreen(int request) {
      super(Component.literal("翼面规划工具"));
      this.request = request;
   }

   void receive(PlannerPayloads.View packet) {
      if (packet.containerId() == this.request && (this.view == null || this.view.token().equals(packet.token()))) {
         this.view = packet;
         wingsById.clear();
         for (var row : packet.rows()) wingsById.put(row.id(), row);
         if (this.viewport != null) {
            this.refresh();
         }
         syncPreview();
      }
   }

   void receiveDirectory(WingDirectoryPayloads.State packet) {
      if (packet.menu() != request || view != null && !view.token().equals(packet.token())) return;
      if (directory != null && (!directory.assembly().equals(packet.assembly()) || directory.revision() != packet.revision())) {
         clearDrag();
      }
      directory = packet;
      visibleDirectory = WingDirectory.visible(packet.rows(), false);
      directoryParents.clear();
      for (var row : packet.rows()) directoryParents.add(row.parent());
      if (selectedNode != null && view != null && packet.assembly().equals(view.ship())
         && visibleDirectory.stream().noneMatch(item -> item.row().id().equals(selectedNode))) clearSelection();
      if (viewport != null) refresh();
   }

   private boolean hasDirectory() {
      return directory != null && view != null && directory.assembly().equals(view.ship());
   }

   private List<WingDirectory.Visible> treeRows() {
      return hasDirectory() ? visibleDirectory : List.of();
   }

   private int rowCount() {
      return hasDirectory() ? directoryRows.size() : view == null ? 0 : view.rows().size();
   }

   private void clearDrag() {
      pressedRow = null;
      draggingRow = false;
      scrollDelay = 0;
   }

   public void removed() {
      orbitDrag = false;
      previewSelection = null;
      previewRequest = null;
      orbitPreview.close();
      clearDrag();
      if (this.minecraft != null && this.minecraft.getConnection() != null) {
         PacketDistributor.sendToServer(
            new PlannerScreenSession.Command(this.request, this.view == null ? PlannerPayloads.NONE : this.view.token(), -1), new CustomPacketPayload[0]
         );
      }

      super.removed();
   }

   private PlannerPayloads.View selectedWingView() {
      return view != null && !groupSelected && view.wing().equals(selectedNode) ? view : null;
   }

   private PlannerRotorPitch selectedRotorPitch() {
      var selected = selectedWingView();
      return selected != null && rotorPitch != null && rotorPitch.rotor()
         && rotorPitch.ship().equals(selected.ship()) && rotorPitch.wing().equals(selected.wing()) ? rotorPitch : null;
   }

   private boolean rotorAnglesLocked() {
      var rotor = selectedRotorPitch();
      return rotor != null && rotor.controlled();
   }

   void receiveRotorPitch(PlannerRotorPitch packet) {
      if (packet.menu() != request || view == null || !packet.token().equals(view.token())) return;
      boolean same = rotorPitch != null && rotorPitch.ship().equals(packet.ship()) && rotorPitch.wing().equals(packet.wing());
      if (packet.geometry() != null || !packet.rotor() || !same) rotorGeometry = packet.geometry();
      rotorPitch = packet;
      if (viewport != null) refresh();
      syncPreview();
   }

   private void action(int action) {
      PlannerPayloads.View v = selectedWingView();
      if (rotorAnglesLocked() && PlannerRotorPitch.isAngleEdit(action)) return;
      if (action == 104 || action == 105) {
         if (v != null) stepPart(v, action == 104 ? -1 : 1);
         return;
      }
      if (action == 101 && canCreateGroup()) {
         namingFolder = null;
         naming = namingGroup = true;
         records = false;
         nameField.setValue("");
         setFocused(nameField);
         nameField.setFocused(true);
         refresh();
         return;
      }
      if (action == 102 && groupSelected) {
         folderEdit(3,selectedNode,WingDirectory.ROOT,"");
         clearSelection();
         refresh();
         return;
      }
      if (action == 100) {
         setPreview3d(!preview3d);
         this.refresh();
         return;
      }
      if (action == 89) {
         this.cellOptions = !this.cellOptions;
         this.fitOptions = false;
         this.refresh();
      } else if (action == 93) {
         this.fitOptions = !this.fitOptions;
         this.measureScroll = 0;
         this.refresh();
      } else if (action == 79) {
         this.showQuarter = !this.showQuarter;
      } else if (action == 78) {
         this.showBlocks = !this.showBlocks;
      } else if (action >= 20 && action <= 23 && this.cellOptions) {
         if (this.selectedParts.size() == 1) {
            this.partition(12, this.selectedParts.getFirst(), PlannerPayloads.NONE, (double)(action - 20), 0.0, 0.0, 0.0);
         }
      } else if (action == 74) {
         if (this.selectedParts.size() == 1) {
            this.partition(12, this.selectedParts.getFirst(), PlannerPayloads.NONE, -1.0, 0.0, 0.0, 0.0);
         }
      } else if (action >= 300 && action < 305) {
         if (v != null && (!this.cellOptions || this.selectedParts.size() == 1)) {
            PacketDistributor.sendToServer(
               new PlannerPayloads.FitEdit(
                  this.request,
                  v.token(),
                  v.ship(),
                  v.wing(),
                  v.revision(),
                  this.cellOptions ? this.selectedParts.getFirst() : PlannerPayloads.NONE,
                  action - 300
               ),
               new CustomPacketPayload[0]
            );
         }
      } else if (action >= 60 && action <= 66) {
         if (this.selectedParts.size() == 1) {
            this.partition(action == 66 ? 11 : action - 55, this.selectedParts.getFirst(), PlannerPayloads.NONE, 0.0, 0.0, 0.0, 0.0);
         }
      } else if (action == 90) {
         this.onClose();
      } else if (action == 91 || action == 92) {
         this.tabPage = Math.clamp(this.tabPage + (action == 91 ? -1 : 1), 0, lastTabPage());
         this.refreshBodyTabs();
      } else if (action == 94) {
         if (hasDirectory() && groupSelected) {
            for (var row : directory.rows()) {
               if (!row.folder() || !row.id().equals(selectedNode)) continue;
               naming = namingGroup = true;
               namingFolder = row.id();
               nameField.setValue(row.name());
               setFocused(nameField);
               nameField.setFocused(true);
               refresh();
               return;
            }
         }
         if (v != null) {
            this.records = false;
            this.naming = true;
            this.namingGroup = false;
            this.namingWing = v.wing();
            this.namingRevision = v.revision();
            this.nameField.setValue(v.name());
            this.setFocused(this.nameField);
            this.nameField.setFocused(true);
         }
      } else if (action == 95) {
         if (!naming || nameField.getValue().isBlank()) return;
         if (namingGroup) {
            folderEdit(namingFolder == null ? 0 : 1, namingFolder == null ? WingDirectory.ROOT : namingFolder,
               groupSelected ? selectedNode : WingDirectory.ROOT, nameField.getValue());
         } else if (!namingGroup && v != null && Objects.equals(this.namingWing, v.wing())) {
            PacketDistributor.sendToServer(
               new PlannerPayloads.NameEdit(this.request, v.token(), v.ship(), this.namingWing, this.namingRevision, this.nameField.getValue()),
               new CustomPacketPayload[0]
            );
         }

         closeNameInput();
      } else if (action == 96) {
         closeNameInput();
      } else if (action == 97) {
         if (v != null) {
            this.action(v.enabled() ? 15 : 16);
         }
      } else if (action == 98) {
         this.naming = false;
         this.records = !this.records;
         this.recordScroll = 0;
      } else if (action == 80) {
         this.showOutline = !this.showOutline;
      } else if (action == 81) {
         this.showAxes = !this.showAxes;
      } else if (action == 82) {
         this.showCurve = !this.showCurve;
      } else if (action == 83) {
         this.showParts = !this.showParts;
      } else if (action == 84) {
         if (preview3d) return;
         this.splitting = !this.splitting;
         this.cutStart = null;
         this.records = this.naming = false;
      } else if (action == 85) {
         if (mergeTarget != null && v != null) {
            PacketDistributor.sendToServer(new WingMaterialFrames.Merge(request,v.token(),v.ship(),v.wing(),mergeTarget,v.revision()));
            mergeTarget = null;
         } else if (!preview3d && this.selectedParts.size() == 2) {
            this.partition(1, this.selectedParts.getFirst(), this.selectedParts.getLast(), 0.0, 0.0, 0.0, 0.0);
         }
      } else if (action == 86 || action == 87) {
         folderEdit(action == 86 ? 7 : 8, WingDirectory.ROOT, WingDirectory.ROOT, "");
         splitting = false;
         cutStart = null;
      } else if (action == 88) {
         if (!preview3d) this.partition(4, PlannerPayloads.NONE, PlannerPayloads.NONE, 0.0, 0.0, 0.0, 0.0);
      } else if (action >= 10000 && action < 10000 + TABS_PER_PAGE && view != null) {
         PacketDistributor.sendToServer(new PlannerScreenSession.Command(this.request, view.token(), action + this.tabPage * TABS_PER_PAGE), new CustomPacketPayload[0]);
      } else if ((action == 8 || action == 18) && view != null) {
         PacketDistributor.sendToServer(new PlannerPayloads.Edit(this.request, view.token(), view.ship(), view.wing(), view.revision(), action));
      } else if (v != null) {
         PacketDistributor.sendToServer(new PlannerPayloads.Edit(this.request, v.token(), v.ship(), v.wing(), v.revision(), action), new CustomPacketPayload[0]);
      }
   }

   private void partition(int action, UUID first, UUID second, double ax, double ay, double bx, double by) {
      PlannerPayloads.View v = selectedWingView();
      if (v != null) {
         PacketDistributor.sendToServer(
            new PlannerPayloads.PartitionEdit(this.request, v.token(), v.ship(), v.wing(), v.revision(), action, first, second, ax, ay, bx, by),
            new CustomPacketPayload[0]
         );
      }

      this.splitting = false;
      this.cutStart = null;
   }

   private Button button(int x, int y, int width, int height, String text, int action) {
      return (Button)this.addRenderableWidget(Button.builder(Component.literal(text), b -> this.action(action)).bounds(x, y, width, height).build());
   }

   private Button optionPair(int column, int y, String text, int action) {
      int width = (OPTION_WIDTH - 3) / 2;
      return button(OPTION_LEFT + column * (width + 3), y, width, 14, text, action);
   }

   private static int fineRowY(int row) {
      return FINE_Y + row * FINE_ROW_HEIGHT;
   }

   private Button toolbar(int index, String label, int action) {
      int x = ROW_LEFT + (index % TOOLBAR_COLUMNS) * (PlannerToolbarButton.WIDTH + TOOLBAR_GAP);
      int y = 29 + (index / TOOLBAR_COLUMNS) * (PlannerToolbarButton.HEIGHT + 2);
      var button = addRenderableWidget(new PlannerToolbarButton(x, y,
         index, label, b -> this.action(action)));
      toolbarButtons.add(button);
      return button;
   }

   private void folderEdit(int op, UUID node, UUID parent, String text) {
      if (!hasDirectory()) return;
      PacketDistributor.sendToServer(new WingDirectoryPayloads.Edit(request,directory.token(),directory.assembly(),
         directory.revision(),op,node,parent,text));
   }

   private Button disabled(int x, int y, int width, int height, String text, String reason) {
      Button b = this.button(x, y, width, height, text, -1);
      b.active = false;
      b.setTooltip(Tooltip.create(Component.literal(reason)));
      return b;
   }

   private void tip(Button b, String message) {
      b.setTooltip(Tooltip.create(Component.literal(message)));
   }

   protected void init() {
      super.init();
      this.viewport = plannerViewport(this.width, this.height);
      this.tabs.clear();
      this.fineControls.clear();
      this.profiles.clear();
      this.positionControls.clear();
      this.frameFlips.clear();
      this.coarseControls.clear();
      this.cellControls.clear();
      this.fitControls.clear();
      this.previewView = null;
      this.previewKey = null;

      for (int i = 0; i < TABS_PER_PAGE; i++) {
         this.tabs.add(this.button(ROW_LEFT + i * (TAB_WIDTH + TAB_GAP), TAB_Y, TAB_WIDTH, 16, "整体"+(i+1), 10000 + i));
      }

      this.previousTabPage = this.button(ROW_LEFT, TAB_Y, PAGE_BUTTON_WIDTH, 16, "<", 91);
      this.nextTabPage = this.button(ROW_LEFT, TAB_Y, PAGE_BUTTON_WIDTH, 16, ">", 92);
      this.button(555, TAB_Y, 15, 16, "×", 90);

      toolbarButtons.clear();
      addFolder = toolbar(0,"添加组",101);
      deleteFolder = toolbar(1,"删除组",102);

      String[] names = new String[]{"低速高升力", "亚声速层流", "跨声速 / 超临界", "超声速"};

      for (int i = 0; i < 4; i++) {
         this.profiles.add(this.button(429, 43 + i * 12, 133, 11, names[i], 20 + i));
      }

      this.symmetric = this.button(OPTION_LEFT, 43, OPTION_WIDTH, 14, "模式：一般机翼", 11);
      this.control = this.button(OPTION_LEFT, CONTROL_Y, OPTION_WIDTH, 14, "控制面：关闭", 36);
      this.tip(this.control,"相邻主翼自动归属；保留本面姿态与力臂，诱导阻力按主翼整组计算");
      this.tip(this.symmetric,"点击切换：一般机翼 → 对称翼（零弯度） → 螺旋桨叶片（径向分段，X展向 / Y法向 / Z弦向）");

      for (int axis = 0; axis < 3; axis++) {
         this.positionControls.add(this.button(461, 65 + axis * 16, 12, 12, "−", 30 + axis * 2));
         this.positionControls.add(this.button(549, 65 + axis * 16, 12, 12, "+", 31 + axis * 2));
      }

      this.coarseControls.add(optionPair(0, COARSE_Y, "−15°", 2));
      this.coarseControls.add(optionPair(1, COARSE_Y, "+15°", 3));

      this.inheritProfile = this.button(429, 93, 133, 12, "继承整翼翼型", 74);
      this.frameFlips.add(this.button(OPTION_LEFT, FLIPS_Y, 42, 14, "翻弦向", 17));
      this.frameFlips.add(this.button(OPTION_LEFT + 45, FLIPS_Y, 42, 14, "翻展向", 4));
      this.frameFlips.add(this.button(OPTION_LEFT + 90, FLIPS_Y, 42, 14, "翻法向", 5));
      String[] fineTips = {"一般机翼：安装角，叶片：桨距角β", "一般机翼：上反角，叶片：挥舞角", "一般机翼：后掠角，叶片：摆振角"};
      int[] fineActions = {26, 28, 24};
      for (int row = 0; row < fineActions.length; row++) {
         Button decrease = this.button(461, fineRowY(row), 12, 12, "<", fineActions[row]);
         Button increase = this.button(549, fineRowY(row), 12, 12, ">", fineActions[row] + 1);
         this.tip(decrease, fineTips[row] + " −1°");
         this.tip(increase, fineTips[row] + " +1°");
         this.fineControls.add(decrease);
         this.fineControls.add(increase);
      }
      Button reset = this.button(526, 242, 36, 12, "重置", 7);
      this.fineControls.add(reset);
      this.tip(reset, "显式以当前机头、几何中心和Y方向重置该翼方向");
      this.outlineButton = optionPair(0, DISPLAY_Y, "■ 轮廓多边形", 80);
      this.partsButton = optionPair(1, DISPLAY_Y, "■ 分片边界", 83);
      this.axesButton = optionPair(0, DISPLAY_Y + 16, "■ 坐标轴", 81);
      this.curveButton = optionPair(1, DISPLAY_Y + 16, "■ 弦长曲线", 82);
      this.cellButton = this.button(OPTION_LEFT, OPTIONS_SWITCH_Y, 90, 14, "分片独立参数", 89);
      this.tip(this.cellButton, "整翼安装角由所有分片继承；分片只覆盖翼型、对称与载荷倍率");
      this.cellControls.add(this.button(429, 43, 133, 16, "翼型", 60));
      this.cellControls.add(this.button(429, 43, 133, 16, "对称翼", 61));
      this.cellControls.add(this.button(429, 85, 18, 15, "−", 62));
      this.cellControls.add(this.button(544, 85, 18, 15, "+", 63));
      this.cellControls.add(this.button(429, 105, 18, 15, "−", 64));
      this.cellControls.add(this.button(544, 105, 18, 15, "+", 65));
      this.cellControls.add(this.button(429, 121, 133, 14, "恢复继承 / 倍率1", 66));
      this.previousCell = this.button(429, 63, 18, 15, "<", 104);
      this.nextCell = this.button(544, 63, 18, 15, ">", 105);
      this.tip(previousCell, "上一分片");
      this.tip(nextCell, "下一分片");
      this.fitButton = this.button(521, OPTIONS_SWITCH_Y, 41, 14, "拟合", 93);
      this.tip(this.fitButton, "只选择近似拟合方式，所有参数由实际方块自动测量；分片参数页面仅修改选中片");

      for (int i = 0; i < 5; i++) {
         this.fitControls.add(this.button(429, 110 + i * 17, 133, 16, WingFit.LABELS[i], 300 + i));
      }

      this.quarterButton = optionPair(0, DISPLAY_Y + 32, "■ 1/4弦线", 79);
      this.gridButton = this.button(137, 158, 105, 11, "■ 实际方块网格", 78);
      this.previewMode = this.button(359, 30, 51, 16, "3D", 100);
      this.pick = toolbar(2,"添加翼块",13);
      this.refit = toolbar(3,"重新识别",18);
      this.splitButton = toolbar(4,"拆分分片",84);
      this.mergeButton = toolbar(5,"合并 · Ctrl点击另一翼行选择斜邻翼面",85);
      this.rename = toolbar(6,"重命名",94);
      this.remove = toolbar(7,"停用 / 恢复",97);
      this.confirm = toolbar(8,"确认",14);
      this.recordsButton = toolbar(9,"缺失记录",98);
      this.undoButton = toolbar(10,"撤销",86);
      this.redoButton = toolbar(11,"重做",87);
      this.resetParts = toolbar(12,"重置分片",88);
      this.inspect = toolbar(13,"查看翼面并确认 · 右Alt确认返回",19);
      this.unbind = this.button(ROW_LEFT,TAB_Y,40,16,"解绑",8);
      this.tip(this.unbind,"解除规划工具与当前整体的绑定");
      this.nameField = (EditBox)this.addRenderableWidget(new EditBox(this.font,155,96,245,19,Component.literal("名称")));
      this.nameField.setMaxLength(32);

      this.saveName = this.button(155, 124, 82, 18, "保存名称", 95);
      this.cancelName = this.button(245, 124, 82, 18, "取消", 96);
      this.saveName.visible = this.cancelName.visible = this.nameField.visible = false;
      this.refresh();
      syncPreview();
   }

   private void setPreview3d(boolean enabled) {
      preview3d = enabled;
      orbitDrag = false;
      if (enabled) {
         syncPreview();
      } else {
         previewSelection = null;
         previewRequest = null;
         orbitPreview.setScene(null);
         orbitPreview.close();
      }
   }

   private void syncPreview() {
      if (!preview3d || selectedWingView() == null || minecraft == null || minecraft.getConnection() == null) return;
      var rotor = selectedRotorPitch();
      if (rotor != null && rotorGeometry != null && !rotorGeometry.empty()) {
         Object state = List.of(rotor.ship(), rotor.wing(), rotorGeometry, rotor.angle());
         if (!state.equals(previewSelection)) {
            previewSelection = state;
            previewRequest = null;
            orbitPreview.setScene(new PitchControllerPreview(request, PitchControllerPreview.Status.READY,
               rotorGeometry, PitchControllerPreview.example().context()).scene(rotor.angle()));
         }
         return;
      }
      Object selection = List.of(view.ship(), view.wing(), view.revision(), view.pending());
      if (selection.equals(previewSelection)) return;
      if (previewRequest == null || !previewRequest.assembly().equals(view.ship()) || !previewRequest.wing().equals(view.wing())) {
         orbitPreview.setScene(null);
         orbitPreview.reset();
      }
      previewSelection = selection;
      previewRequest = new WingPreviewPayload.Key(request, view.token(), view.ship(), view.wing(), view.revision(), ++previewSerial);
      if (!view.wing().equals(PlannerPayloads.NONE)) PacketDistributor.sendToServer(new WingPreviewPayload.Request(previewRequest));
   }

   void receivePreview(WingPreviewPayload.Scene scene) {
      if (scene.key().equals(previewRequest) && (selectedRotorPitch() == null || rotorGeometry == null || rotorGeometry.empty()))
         orbitPreview.setScene(scene);
   }

   private int lastTabPage() {
      return view == null ? 0 : Math.max(0, (view.ships().size() - 1) / TABS_PER_PAGE);
   }

   private void refreshBodyTabs() {
      tabPage = Math.clamp(tabPage, 0, lastTabPage());
      int first = tabPage * TABS_PER_PAGE;
      int visible = view == null ? 0 : Math.min(TABS_PER_PAGE, view.ships().size() - first);
      for (int i = 0; i < tabs.size(); i++) {
         Button button = tabs.get(i);
         button.visible = button.active = i < visible;
         if (button.visible) {
            int index = first + i;
            button.setMessage(Component.literal((view.body() == index ? "● " : "") + "整体" + (index + 1)));
            button.setTooltip(Tooltip.create(Component.literal("控制器管理的物理整体 " + view.ships().get(index))));
         }
      }
      int nextX = ROW_LEFT + visible * (TAB_WIDTH + TAB_GAP);
      boolean paged = lastTabPage() > 0;
      previousTabPage.visible = nextTabPage.visible = paged;
      previousTabPage.active = paged && tabPage > 0;
      nextTabPage.active = paged && tabPage < lastTabPage();
      previousTabPage.setX(nextX);
      nextTabPage.setX(nextX + PAGE_BUTTON_WIDTH + TAB_GAP);
      unbind.visible = visible > 0;
      unbind.setX(nextX + (paged ? 2 * (PAGE_BUTTON_WIDTH + TAB_GAP) : 0));
   }

   private void refresh() {
      PlannerPayloads.View v = this.view;
      if (v != null && (!Objects.equals(this.lastShip, v.ship()) || !Objects.equals(this.lastWing, v.wing()))) {
         if (!Objects.equals(this.lastShip, v.ship())) {
            this.tabPage = v.body() / TABS_PER_PAGE;
            this.wingScroll = 0;
            clearDrag();
            clearSelection();
         }
         this.measureScroll = 0;
         this.selectedParts.clear();
         this.mergeTarget = null;
         this.splitting = false;
         this.cutStart = null;
         this.previewMap = null;
         if (naming && !namingGroup && !Objects.equals(namingWing, v.wing())) closeNameInput();

         this.lastShip = v.ship();
         this.lastWing = v.wing();
      }

      boolean ready = selectedWingView() != null && v.active() && !v.pending();
      boolean edit = ready && v.enabled();
      if (selectedWingView() != null) {
         Set<UUID> activeParts = v.partition().cells().stream().map(WingPartition.Cell::id).collect(Collectors.toSet());
         this.selectedParts.retainAll(activeParts);
         if (this.selectedParts.isEmpty() && !activeParts.isEmpty()) {
            this.selectedParts.add(v.partition().cells().getFirst().id());
         }

         if (this.partitionRevision != v.revision()) {
            this.splitting = false;
            this.cutStart = null;
            this.partitionRevision = v.revision();
         }
      }

      this.refreshBodyTabs();

      directoryRows=treeRows();
      this.wingScroll = Math.clamp(this.wingScroll, 0, Math.max(0, rowCount() - VISIBLE_ROWS));
      addFolder.active = canCreateGroup() && !naming && !records;
      deleteFolder.active = hasDirectory() && groupSelected && !naming && !records;

      for (int ix = 0; ix < this.profiles.size(); ix++) {
         Button b = this.profiles.get(ix);
         b.visible = this.fitOptions;
         b.active = edit;
         b.setMessage(Component.literal((v != null && (int)v.value(20) == ix ? "● " : "○ ") + new String[]{"低速高升力", "亚声速层流", "跨声速 / 超临界", "超声速"}[ix]));
      }

      for (Button b : this.positionControls) {
         b.visible = !this.fitOptions && !this.cellOptions;
         b.active = edit;
         this.tip(b, "每步1/16格，移动整翼的气动几何和力臂；不会移动真实方块");
      }

      boolean anglesLocked = rotorAnglesLocked();
      symmetric.visible = control.visible = !fitOptions && !cellOptions;
      symmetric.active = control.active = edit && !anglesLocked;
      for (Button b : fineControls) {
         b.active = edit && !anglesLocked;
         b.visible = !fitOptions;
      }

      for (Button flip : frameFlips) {
         flip.visible = !fitOptions;
         flip.active = edit && !anglesLocked;
      }
      for(Button coarse:coarseControls){coarse.visible=!fitOptions&&!cellOptions;coarse.active=edit&&!anglesLocked;}
      previousCell.visible = nextCell.visible = cellOptions && !fitOptions;
      previousCell.active = nextCell.active = edit && v.partition().cells().size() > 1;

      WingPartition.Cell cell = selectedWingView() != null && this.selectedParts.size() == 1
         ? v.partition().cells().stream().filter(c -> this.selectedParts.contains(c.id())).findFirst().orElse(null)
         : null;

      for (Button b : this.cellControls) {
         b.visible = this.cellOptions && !this.fitOptions;
         b.active = edit && cell != null;
      }

      this.cellControls.getFirst().visible = false;
      this.inheritProfile.visible = this.cellOptions && this.fitOptions;
      this.inheritProfile.active = edit && cell != null;
      if (this.cellOptions && cell != null) {
         for (int ix = 0; ix < this.profiles.size(); ix++) {
            this.profiles.get(ix).setMessage(Component.literal((cell.parameters().profile() == ix ? "● " : "○ ") + WingProfile.from(ix).label));
         }
      }

      this.gridButton.setMessage(Component.literal((this.showBlocks ? "■" : "□") + " 实际方块网格"));
      this.gridButton.visible = !preview3d;
      this.previewMode.visible = !naming && !records && !splitting;
      this.previewMode.active = selectedWingView() != null;
      this.previewMode.setMessage(Component.literal(preview3d ? "俯视" : "3D"));
      if (cell != null) {
         WingPartition.Parameters param = cell.parameters();
         this.cellControls.get(0).setMessage(Component.literal("翼型：" + (param.profile() < 0 ? "继承整翼" : WingProfile.from(param.profile()).label)));
         this.cellControls.get(1).setMessage(Component.literal("对称：" + (param.symmetry() < 0 ? "继承整翼" : (param.symmetry() == 1 ? "是" : "否"))));
      }

      this.fitButton.active = edit && (!this.cellOptions || cell != null);
      this.fitButton.setMessage(Component.literal(this.fitOptions ? "返回" : "拟合"));

      for (int ix = 0; ix < this.fitControls.size(); ix++) {
         Button b = this.fitControls.get(ix);
         b.visible = this.fitOptions;
         b.active = edit && (!this.cellOptions || cell != null);
         int mode = ix;
         boolean selected = v != null
            && !v.partition().fits().isEmpty()
            && (
               this.cellOptions
                  ? v.partition().fits().stream().anyMatch(f -> this.selectedParts.contains(f.cell()) && f.mode() == mode)
                  : v.partition().fits().stream().allMatch(f -> f.mode() == mode)
            );
         b.setMessage(Component.literal((selected ? "● " : "○ ") + WingFit.LABELS[ix]));
      }

      this.quarterButton.setMessage(Component.literal((this.showQuarter ? "■" : "□") + " 1/4弦线"));
      this.cellButton.active = ready;
      this.cellButton.setMessage(Component.literal(this.cellOptions ? "返回整翼参数" : "分片独立参数"));
      this.pick.active = edit;
      this.rename.active = deleteFolder.active || ready;
      this.remove.active = ready;
      this.confirm.active = edit && (!v.confirmed() || v.review());
      this.refit.active = v != null && v.active() && !v.pending();
      this.unbind.active = v != null && !v.ships().isEmpty();
      this.recordsButton.active = v != null && (this.records || !v.missing().isEmpty());
      ((PlannerToolbarButton) remove).describe(v != null && !v.enabled() ? "恢复翼面" : "停用翼面");
      this.control.setMessage(Component.literal(anglesLocked ? "桨距控制器已接管" : "控制面："+(v!=null&&v.value(115)>0?"开启":"关闭")));
      this.symmetric.setMessage(Component.literal(anglesLocked ? "模式：螺旋桨叶片"
         : "模式："+(v==null?WingMode.GENERAL:WingMode.from((int)v.value(109))).label));
      this.inspect.active=ready;
      ((PlannerToolbarButton) recordsButton).describe(this.records ? "返回翼面" : "缺失记录");
      this.outlineButton.setMessage(Component.literal((this.showOutline ? "■" : "□") + " 轮廓多边形"));
      this.axesButton.setMessage(Component.literal((this.showAxes ? "■" : "□") + " 坐标轴"));
      this.curveButton.setMessage(Component.literal((this.showCurve ? "■" : "□") + " 弦长曲线"));
      this.splitButton.active = !preview3d && edit && v.partition().cells().size() < 16 && this.selectedParts.size() == 1;
      this.mergeButton.active = edit && (mergeTarget != null || !preview3d && this.selectedParts.size() == 2);
      this.undoButton.active = hasDirectory() && directory.undo() && !naming && !records;
      this.redoButton.active = hasDirectory() && directory.redo() && !naming && !records;
      this.resetParts.active = !preview3d && edit && (v.partition().cells().size() > 1 || !v.partition().message().isBlank());
      this.partsButton.setMessage(Component.literal((this.showParts ? "■" : "□") + " 分片边界"));
      ((PlannerToolbarButton) splitButton).describe(preview3d ? "在俯视图中拆分分片" : splitting ? "取消拆分" : "拆分分片");
      this.nameField.visible = this.saveName.visible = this.cancelName.visible = this.naming;
      this.saveName.active = !nameField.getValue().isBlank() && (namingGroup ? hasDirectory() : ready);
   }

   public void tick() {
      if (this.minecraft != null && this.minecraft.player != null && WingPlannerItem.held(this.minecraft.player).isEmpty()) {
         this.onClose();
      } else {
         if (draggingRow && ++scrollDelay >= 4) {
            scrollDelay = 0;
            double x = vx(minecraft.mouseHandler.xpos() * width / minecraft.getWindow().getScreenWidth());
            double y = vy(minecraft.mouseHandler.ypos() * height / minecraft.getWindow().getScreenHeight());
            if (inRows(x, y) && y < LIST_TOP + 4) wingScroll--;
            if (inRows(x, y) && y >= LIST_TOP + VISIBLE_ROWS * ROW_HEIGHT - 4) wingScroll++;
         }
         this.refresh();
      }
   }

   public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
      this.renderTransparentBackground(g);
      this.viewport = plannerViewport(this.width, this.height);
      int mx = (int)Math.floor(this.viewport.localX(mouseX));
      int my = (int)Math.floor(this.viewport.localY(mouseY));
      g.pose().pushPose();
      g.pose().translate(this.viewport.x(), this.viewport.y(), 0.0);
      g.pose().scale((float)this.viewport.scale(), (float)this.viewport.scale(), 1.0F);
      this.renderBg(g, partial, mx, my);
      this.renderLabels(g, mx, my);

      for (Renderable widget : this.renderables) {
         widget.render(g, mx, my, partial);
      }

      g.pose().popPose();
   }

   private static PlannerLayout.Viewport plannerViewport(int width, int height) {
      int canvasWidth = PlannerLayout.WIDTH - CANVAS_LEFT;
      double scale = Math.max(.1, Math.min((width - 6.) / canvasWidth, (height - 6.) / PlannerLayout.HEIGHT));
      return new PlannerLayout.Viewport(scale, (width - canvasWidth * scale) / 2 - CANVAS_LEFT * scale,
         (height - PlannerLayout.HEIGHT * scale) / 2);
   }

   private void panel(GuiGraphics g, PlannerLayout.Rect r) {
      g.fill(r.x(), r.y(), r.x() + r.w(), r.y() + r.h(), -15261398);
      g.renderOutline(r.x(), r.y(), r.w(), r.h(), -13350568);
   }

   protected void renderBg(GuiGraphics g, float partial, int mx, int my) {
      g.fill(CANVAS_LEFT, 0, PlannerLayout.WIDTH, PlannerLayout.HEIGHT, -182836435);
      g.renderOutline(CANVAS_LEFT, 0, PlannerLayout.WIDTH - CANVAS_LEFT, PlannerLayout.HEIGHT, -13350568);

      for (PlannerLayout.Rect r : List.of(DIRECTORY_PANEL, PlannerLayout.PREVIEW, PlannerLayout.CURVE, PlannerLayout.MEASURE, PlannerLayout.OPTIONS)) {
         this.panel(g, r);
      }
   }

   private void text(GuiGraphics g, String s, int x, int y, int color, int width) {
      g.drawString(this.font, this.font.plainSubstrByWidth(s, Math.max(1, width)), x, y, color, false);
   }

   protected void renderLabels(GuiGraphics g, int mx, int my) {

      drawWingRows(g,mx,my);
      if (view != null) {
         String status = hasDirectory() && !directory.message().isBlank() && !directory.message().equals("目录已保存")
            ? directory.message() : view.message();
         text(g,status,ROW_LEFT + 1,FOOTER_Y,0xff9baab7,333 - ROW_LEFT);
         if (selectedWingView() != null) text(g,"选中："+view.name(),338,FOOTER_Y,0xff69ceda,82);
      }
      this.text(g, preview3d ? "① 立体预览" : "① 俯视预览", 145, 32, MUTED, 115);
      this.text(g, "② 弦长曲线 c(d)", 145, 173, -7362632, 260);
      this.text(g, "③ 测量", 145, 217, -7362632, 260);
      this.text(g, this.fitOptions ? (this.cellOptions ? "选中片翼型 / 拟合" : "整翼翼型 / 拟合") : (this.cellOptions ? "选中分片参数" : "整翼参数"), 429, 32, -7362632, 133);
      if (!this.fitOptions) {
         this.text(g, cellOptions ? "翻转轴向" : "朝向（粗调）", OPTION_LEFT,
            cellOptions ? FLIPS_Y - 12 : COARSE_HEADING_Y, MUTED, OPTION_WIDTH);
         this.text(g, "微调（角度）", OPTION_LEFT, FINE_HEADING_Y, MUTED, OPTION_WIDTH);
         boolean blade = selectedRotorPitch() != null || this.view != null && this.view.value(109) == 2;
         this.text(g, blade?"桨距β":"安装角", 430, fineRowY(0) + 2, MUTED, 27);
         this.text(g, blade?"挥舞角":"上反角", 430, fineRowY(1) + 2, MUTED, 27);
         this.text(g, blade?"摆振角":"后掠角", 430, fineRowY(2) + 2, MUTED, 27);
      }

      g.fill(OPTION_LEFT, DISPLAY_HEADING_Y - 3, OPTION_LEFT + OPTION_WIDTH, DISPLAY_HEADING_Y - 2, BORDER);
      this.text(g, "预览显示", OPTION_LEFT, DISPLAY_HEADING_Y, MUTED, OPTION_WIDTH);
      PlannerPayloads.View v = selectedWingView();
      if (v == null && !naming && !records) {
         this.text(g, view == null ? "正在同步服务端数据…" : "在目录中选择翼面", 150, 75, -2365458, 250);
      } else if (v != null || records && view != null) {
         if (v == null) {
            missing(g, view);
            return;
         }
         this.text(g, "分片 " + v.partition().cells().size() + "/16 · 选 " + this.selectedParts.size(), 264, 32, CYAN, 90);
         this.text(g, v.partition().message(), 355, 10, -7362632, 192);
         if (!this.fitOptions && !this.cellOptions) {
            for (int axis = 0; axis < 3; axis++) {
               this.text(g, new String[]{"X位移", "Y位移", "Z位移"}[axis], 429, 67 + axis * 16, -7362632, 30);
               this.text(g, String.format(Locale.ROOT, "%+.3f", v.value(106 + axis)), 478, 67 + axis * 16, -2365458, 68);
            }
         }

         if (!this.fitOptions) {
            var rotor = selectedRotorPitch();
            double pitch = v.value(99) + (rotor == null ? 0 : rotor.angle());
            this.text(g, String.format(Locale.ROOT, "%+.1f°", pitch), 485, fineRowY(0) + 2, TEXT, 58);
            boolean locked = rotor != null && rotor.controlled();
            this.text(g, locked ? "—" : String.format(Locale.ROOT, "%+.1f°", v.value(100)), 485, fineRowY(1) + 2, TEXT, 58);
            this.text(g, locked ? "—" : String.format(Locale.ROOT, "%+.1f°", v.value(101)), 485, fineRowY(2) + 2, TEXT, 58);
            if (this.cellOptions) {
               WingPartition.Cell cell = v.partition().cells().stream().filter(c -> this.selectedParts.contains(c.id())).findFirst().orElse(null);
               if (cell != null) {
                  int index = v.partition().cells().indexOf(cell);
                  this.text(g, "分片 " + (index + 1) + " / " + v.partition().cells().size(), 465, 67, TEXT, 76);
                  this.text(g, String.format(Locale.ROOT, "升力 × %.1f", cell.parameters().liftScale()), 455, 89, -2365458, 85);
                  this.text(g, String.format(Locale.ROOT, "阻力 × %.1f", cell.parameters().dragScale()), 455, 109, -2365458, 85);
               }

            }
         }

         if (this.fitOptions) {
            this.text(g, String.format(Locale.ROOT, "按搭建测量 · e %.3f", v.value(102)), 429, 199, -11478297, 133);
         }

         if (this.records) {
            this.missing(g, v);
         } else {
            this.preview(g, v, mx, my);
         }

         if (this.showCurve && !v.wings().isEmpty()) {
            this.curve(g, v);
         } else {
            this.text(g, this.showCurve ? "暂无翼面测量数据" : "曲线显示已关闭", 151, 188, -7362632, 250);
         }

         this.measurements(g, v);
         String status = v.pending() ? "重建中：暂停旧载荷" : (!v.enabled() ? "已停用 · 可恢复" : (v.review() ? "结构已变化 · 待复核" : (v.confirmed() ? "已确认" : "自动识别 · 未确认")));
         this.text(g, status, OPTION_LEFT, FOOTER_Y, v.review() ? -17047 : MUTED, OPTION_WIDTH);
         if (DIRECTORY_PANEL.contains(mx, my) && rowCount() > VISIBLE_ROWS) {
            this.text(g, "滚轮查看更多", ROW_LEFT + 4, LIST_TOP + VISIBLE_ROWS * ROW_HEIGHT + 2, MUTED, 112);
         }
      }
      if (naming) {
         g.fill(145, 51, 407, 157, -14800074);
         String title = !namingGroup ? "重命名翼面" : namingFolder != null ? "重命名组" : groupSelected ? "新建二级组" : "新建一级组";
         text(g, title + "（最多32字）", 155, 62, TEXT, 240);
      }
   }

   private static boolean inRows(double x, double y) {
      return x >= ROW_LEFT && x < ROW_RIGHT && y >= LIST_TOP && y < LIST_TOP + VISIBLE_ROWS * ROW_HEIGHT;
   }

   private static boolean rootStrip(double x, double y) {
      return x >= ROW_LEFT && x < ROW_RIGHT && y >= 66 && y < LIST_TOP;
   }

   private static int rowIndent(WingDirectory.Visible item) {
      return ROW_LEFT + 3 + Math.min(6, item.depth()) * 14;
   }

   private Drop dropAt(double x, double y) {
      if (!hasDirectory() || !draggingRow || directory.revision() != dragRevision) return null;
      if (rootStrip(x, y)) return new Drop(2, WingDirectory.ROOT, 66, ROW_LEFT + 2);
      if (!inRows(x, y)) return null;
      int index = (int)((y - LIST_TOP) / ROW_HEIGHT);
      if (index + wingScroll >= directoryRows.size()) return null;
      var item = directoryRows.get(index + wingScroll);
      var row = item.row();
      if (row.id().equals(pressedRow.id()) || row.locked()) return null;
      int start = rowIndent(item);
      int top = LIST_TOP + index * ROW_HEIGHT;
      if (row.folder()) {
         return new Drop(2, row.id(), top, start);
      }
      boolean after = y >= top + ROW_HEIGHT / 2.0;
      return new Drop(after ? 6 : 5, row.id(), top + (after ? ROW_HEIGHT - 1 : 0), start);
   }

   private void drawWingRows(GuiGraphics g, int mouseX, int mouseY) {
      if (view == null) return;
      Drop drop = dropAt(mouseX, mouseY);
      if (hasDirectory()) {
         boolean rootDrop = drop != null && drop.target().equals(WingDirectory.ROOT);
         g.fill(ROW_LEFT, 66, ROW_RIGHT, LIST_TOP - 1, rootDrop ? 0xff275965 : 0xff19232d);
         text(g, draggingRow ? "拖到此处移至根目录" : "翼面目录", ROW_LEFT + 3, 70,
            rootDrop ? 0xffb1f4ec : 0xff9baebc, ROW_RIGHT - ROW_LEFT - 6);
      }
      boolean tree = hasDirectory();
      int count = rowCount();
      for (int i = 0; i < VISIBLE_ROWS && i + wingScroll < count; i++) {
         int index = i + wingScroll, y = LIST_TOP + i * ROW_HEIGHT;
         var item = tree ? directoryRows.get(index) : null;
         var node = item == null ? null : item.row();
         boolean folder = node != null && node.folder();
         var wing = folder ? null : node == null ? view.rows().get(index) : wingsById.get(node.id());
         UUID id = node == null ? wing.id() : node.id();
         boolean chosen = id.equals(selectedNode);
         boolean source = draggingRow && id.equals(pressedRow.id());
         int start = item == null ? ROW_LEFT + 3 : rowIndent(item);
         if (chosen || folder || mouseX >= ROW_LEFT && mouseX < ROW_RIGHT && mouseY >= y && mouseY < y + ROW_HEIGHT) {
            g.fill(ROW_LEFT, y, ROW_RIGHT, y + ROW_HEIGHT - 1, source ? 0xff243036 : chosen ? 0xff21434e : folder ? 0xff222d36 : 0xff273746);
         }
         if (chosen) g.fill(ROW_LEFT, y, ROW_LEFT + 2, y + ROW_HEIGHT - 1, 0xff57cedd);
         if (id.equals(mergeTarget)) g.fill(ROW_RIGHT - 2, y + 3, ROW_RIGHT, y + ROW_HEIGHT - 3, 0xffd9ac69);
         g.fill(ROW_LEFT + 3, y + ROW_HEIGHT - 1, ROW_RIGHT - 1, y + ROW_HEIGHT, 0xff293540);
         if (node != null && (folder || directoryParents.contains(id))) {
            drawFolderArrow(g, start, y, node.collapsed());
            start += 10;
         }
         if (folder) {
            boolean accepts = drop != null && drop.operation() == 2 && id.equals(drop.target());
            if (accepts) g.fill(ROW_LEFT, y, ROW_RIGHT, y + ROW_HEIGHT - 1, 0xff365b61);
            int tint = accepts ? 0xffffdf98 : 0xffd9ac69;
            g.fill(start, y + 5, start + 5, y + 7, tint);
            g.fill(start, y + 7, start + 11, y + 13, tint);
            text(g, node.name(), start + 14, y + 4, 0xffdce3e7, 113 - start);
         } else {
            drawWingIcon(g, start, y, wing == null ? PlannerPayloads.WingIcon.STANDARD : wing.icon());
            text(g, node == null ? wing.name() : node.name(), start + 14, y + 4,
               source || wing != null && !wing.enabled() ? 0xff7f8d95 : 0xffe2e9ed, 86 - start);
            if (wing != null) text(g, String.format(Locale.ROOT,"%.1f",wing.area()), 103, y + 4, 0xff9aaab4, 25);
         }
      }
      if (drop != null && drop.operation() != 2) {
         g.fill(drop.indent(), drop.y(), ROW_RIGHT, drop.y() + 1, 0xff81e6d9);
         g.fill(drop.indent(), drop.y() - 1, drop.indent() + 3, drop.y() + 2, 0xff81e6d9);
      }
   }

   private void missing(GuiGraphics g, PlannerPayloads.View v) {
      this.text(g, "缺失记录：补回锚点后重新匹配", 147, 49, -17047, 260);
      int visible = 4;
      this.recordScroll = Math.min(this.recordScroll, Math.max(0, v.missing().size() - visible));

      for (int i = 0; i < visible && i + this.recordScroll < v.missing().size(); i++) {
         WingSettings.Missing row = v.missing().get(i + this.recordScroll);
         String name = row.name().isBlank() ? "未命名翼 " + row.id().toString().substring(0, 8) : row.name();
         this.text(g, name, 149, 67 + i * 22, -2365458, 254);
         this.text(g, (row.disabled() ? "已停用" : "已保存") + " · 原 " + row.blocks() + " 块 · 当前无施力", 149, 77 + i * 22, -2516856, 254);
      }
   }

   private void measurements(GuiGraphics g, PlannerPayloads.View v) {
      ArrayList<String> lines = new ArrayList<>();
      if (v.wings().isEmpty()) {
         lines.add("没有已识别翼面");
         lines.add("先放风帆，再点击重新识别");
         if (!v.message().isBlank()) {
            lines.add(v.message());
         }
      } else {
         if(v.value(109)==2){
            lines.add(String.format(Locale.ROOT,"根半径 r_root  %.3f m",v.value(110)));
            lines.add(String.format(Locale.ROOT,"尖半径 r_tip   %.3f m",v.value(111)));
            lines.add(String.format(Locale.ROOT,"叶片展长 b     %.3f m",v.value(112)));
            lines.add("叶片坐标：X径向 / Y法向 / Z弦向");
            lines.add("径向计算分段："+(int)v.value(113)+" · 各段使用 ω×r");
            if(v.value(114)==0)lines.add("未找到转轴：半径参考该刚体几何中心");
         }
         lines.add(String.format(Locale.ROOT, "面积             %.2f m²", v.value(0)));
         lines.add(String.format(Locale.ROOT, "展长             %.2f m", v.value(1)));
         lines.add(String.format(Locale.ROOT, "展弦比           %.2f", v.value(3)));
         lines.add(String.format(Locale.ROOT, "平均弦           %.2f m", v.value(2)));
         lines.add(String.format(Locale.ROOT, "厚度比           %.1f%%", v.value(25) * 100.0));
         lines.add(sweepLabel("", v.value(29)));
         lines.add("编辑分片         " + v.partition().cells().size() + " / 16（同一求解域）");
         lines.add(
            String.format(
               Locale.ROOT,
               "选中分片面积     %.2f m²",
               v.partition().areas().stream().filter(a -> this.selectedParts.contains(a.id())).mapToDouble(WingPartition.Measurement::area).sum()
            )
         );
         lines.add(String.format(Locale.ROOT, "平均气动弦       %.2f m", v.value(26)));
         lines.add(String.format(Locale.ROOT, "根弦/梢弦        %.2f / %.2f", v.value(27), v.value(28)));
         lines.add("推荐翼型         " + WingProfile.from((int)v.value(33)).label);
         lines.add("当前翼           " + (v.name().isBlank() ? "翼" + (v.selected() + 1) : v.name()));
      }

      if (!v.wings().isEmpty()) {
         ArrayList<String> measurements = new ArrayList<>();

         for (PlannerPayloads.FitView f : v.partition().fits()) {
            if (this.selectedParts.contains(f.cell())) {
               measurements.add("选片：" + WingFit.LABELS[f.mode()]);
               measurements.add(String.format(Locale.ROOT, (f.mode() >= 3 ? "最大弦" : "根弦") + " %.2f · 梢弦 %.2f", f.root(), f.tip()));
               measurements.add(String.format(Locale.ROOT, "展长 %.2f · 估算 e %.3f", f.span(), f.efficiency()));
               measurements.add(sweepLabel("前缘", f.leadingSweep()) + " · " + sweepLabel("后缘", f.trailingSweep()));
               if (f.mode() == 4) {
                  measurements.add(String.format(Locale.ROOT, "实测椭圆混合 %.0f%%", f.blend() * 100.0));
               }
            }
         }

         measurements.add(String.format(Locale.ROOT, "整翼 c(d) 估算 e %.3f", v.value(102)));
         if (this.fitOptions) {
            lines.addAll(0, measurements);
         } else {
            lines.addAll(measurements);
         }
      }

      this.measureScroll = Math.min(this.measureScroll, Math.max(0, lines.size() - MEASURE_ROWS));

      for (int i = 0; i < MEASURE_ROWS && i + this.measureScroll < lines.size(); i++) {
         this.text(g, lines.get(i + this.measureScroll), 146, MEASURE_LINES_Y + i * MEASURE_ROW_HEIGHT,
            i == 4 ? CYAN : TEXT, 261);
      }

      if (lines.size() > MEASURE_ROWS) {
         this.text(g, "滚轮查看更多", 334, 217, -7362632, 76);
      }
   }

   private void curve(GuiGraphics g, PlannerPayloads.View v) {
      int x = 146;
      int y = 185;
      int w = 260;
      int h = 17;
      double min = Double.POSITIVE_INFINITY;
      double max = -min;
      double peak = 0.0;

      for (int i = 0; i < 32; i++) {
         min = Math.min(min, v.value(35 + i * 2));
         max = Math.max(max, v.value(35 + i * 2));
         peak = Math.max(peak, v.value(36 + i * 2));
      }

      if (!(peak <= 0.0)) {
         g.fill(x, y, x + w, y + h, -15721950);
         g.fill(x, y + h - 1, x + w, y + h, -13350568);

         for (int i = 1; i < 32; i++) {
            double ax = (double)x + (v.value(35 + (i - 1) * 2) - min) / Math.max(1.0E-9, max - min) * (double)(w - 1);
            double bx = (double)x + (v.value(35 + i * 2) - min) / Math.max(1.0E-9, max - min) * (double)(w - 1);
            double ay = (double)(y + h - 1) - v.value(36 + (i - 1) * 2) / peak * (double)(h - 2);
            double by = (double)(y + h - 1) - v.value(36 + i * 2) / peak * (double)(h - 2);

            for (int px = (int)Math.ceil(ax); (double)px <= Math.floor(bx); px++) {
               double yy = ay + (by - ay) * ((double)px - ax) / Math.max(1.0E-9, bx - ax);
               g.fill(px, (int)yy, px + 1, y + h - 1, -14860727);
            }

            line(g, ax, ay, bx, by, -11478297);
         }
      }
   }

   private static String sweepLabel(String edge, double degrees) {
      return String.format(Locale.ROOT, "%s%s %.1f°", edge, degrees < -1.0E-4 ? "前掠" : "后掠", Math.abs(degrees));
   }

   private void preview(GuiGraphics g, PlannerPayloads.View v, int mx, int my) {
      int x = 146;
      int y = 51;
      int w = 261;
      int h = 106;
      g.fill(x, y, x + w, y + h, -15524313);
      if (preview3d) {
         int display = (showAxes ? 1 : 0) | (showQuarter ? 2 : 0) | (showParts ? 4 : 0) | (showOutline ? 8 : 0);
         if (orbitPreview.draw(g, x, y, w, h, display)) {
            this.text(g, "拖拽旋转 · 滚轮缩放 · 右键复位", x + 5, y + 4, -7362632, w - 10);
         } else {
            this.text(g, orbitPreview.ready() || v.wings().isEmpty() ? "暂无可显示的 3D 网格" : "正在同步 3D 网格…", x + 8, y + 14, -7362632, w - 16);
         }
         return;
      }
      Object key = List.of(
         v.ship(), v.wing(), v.revision(), this.showOutline, this.showParts, this.showQuarter, this.showBlocks, List.<UUID>copyOf(this.selectedParts)
      );
      if (!key.equals(this.previewKey)) {
         this.buildPreview(v);
         this.previewKey = key;
         this.previewView = v;
      }

      double[][] edges = this.previewEdges;
      if (edges.length == 0) {
         this.text(g, "暂无可显示翼面", x + 9, y + 15, -7362632, w - 18);
      } else {
         for (int[] run : this.previewRuns) {
            g.fill(run[0], run[1], run[2], run[1] + 1, run[3]);
         }

         if (this.splitting) {
            double[] point = this.previewMap.plane((double)Math.max(x, Math.min(x + w - 1, mx)), (double)Math.max(y, Math.min(y + h - 1, my)));
            double station = Math.max(this.spanMin, Math.min(this.spanMax, point[1]));
            double[] ca = this.previewMap.screen(this.chordMin - 1.0, station);
            double[] cb = this.previewMap.screen(this.chordMax + 1.0, station);
            dashed(g, ca[0], ca[1], cb[0], cb[1], -34953);
            double percent = 100.0 * (station - this.spanMin) / Math.max(1.0E-9, this.spanMax - this.spanMin);
            this.text(g, String.format(Locale.ROOT, "展向 %.1f%% · 单击切割", percent), x + 4, y + h - 12, -16539, w - 8);
         }

         int axis = Math.abs(v.value(17)) > 0.9 ? 0 : (Math.abs(v.value(18)) > 0.9 ? 1 : 2);
         int pa = axis == 0 ? 2 : 0;
         int pb = axis == 1 ? 2 : 1;
         if(this.showAxes&&v.value(109)==2){this.text(g,"X径向 / Y法向 / Z弦向",x+5,y+h-13,-9380442,w-10);}
         if (this.showAxes) {
            int ox = x + w - 48;
            int oy = y + h - 25;
            double fx = v.value((v.value(109)==2?14:11) + pa);
            double fy = -v.value((v.value(109)==2?14:11) + pb);
            double sx = v.value((v.value(109)==2?11:14) + pa);
            double sy = -v.value((v.value(109)==2?11:14) + pb);
            line(g, (double)ox, (double)oy, (double)ox + 18.0 * fx, (double)oy + 18.0 * fy, -39322);
            line(g, (double)ox, (double)oy, (double)ox + 18.0 * sx, (double)oy + 18.0 * sy, -10117121);
            g.fill(ox - 1, oy - 1, ox + 2, oy + 2, -9380442);
         }

         this.text(g, this.splitting ? "平行弦向切割（Esc取消）" : "灰线实际方块 · 青线蒙皮 · 虚线切口", x + 4, y + 3, -7362632, 250);
      }
   }

   private void buildPreview(PlannerPayloads.View v) {
      int x = 146;
      int y = 51;
      int w = 261;
      int h = 106;
      this.previewBuilds++;
      this.previewRuns.clear();
      double[][] edges = v.edges();
      this.previewEdges = edges;
      if (edges.length != 0) {
         this.spanMin = this.chordMin = Double.POSITIVE_INFINITY;
         this.spanMax = this.chordMax = Double.NEGATIVE_INFINITY;

         for (double[] edge : edges) {
            for (int i = 0; i < 4; i += 2) {
               this.chordMin = Math.min(this.chordMin, edge[i]);
               this.chordMax = Math.max(this.chordMax, edge[i]);
               this.spanMin = Math.min(this.spanMin, edge[i + 1]);
               this.spanMax = Math.max(this.spanMax, edge[i + 1]);
            }
         }

         int axis = Math.abs(v.value(17)) > 0.9 ? 0 : (Math.abs(v.value(18)) > 0.9 ? 1 : 2);
         int pa = axis == 0 ? 2 : 0;
         int pb = axis == 1 ? 2 : 1;

         for (double[] e : edges) {
            for (int i = 0; i < 4; i += 2) {
               double c = e[i];
               double s = e[i + 1];
               e[i] = c * v.value(11 + pa) + s * v.value(14 + pa);
               e[i + 1] = c * v.value(11 + pb) + s * v.value(14 + pb);
            }
         }

         double minX = Double.POSITIVE_INFINITY;
         double minY = minX;
         double maxX = -minX;
         double maxY = -minX;

         for (double[] e : edges) {
            for (int i = 0; i < 4; i += 2) {
               minX = Math.min(minX, e[i]);
               maxX = Math.max(maxX, e[i]);
               minY = Math.min(minY, e[i + 1]);
               maxY = Math.max(maxY, e[i + 1]);
            }
         }

         if (this.showBlocks) {
            for (double[] e : v.blocks()) {
               for (int i = 0; i < 4; i += 2) {
                  double a = e[i] * v.value(11 + pa) + e[i + 1] * v.value(14 + pa);
                  double b = e[i] * v.value(11 + pb) + e[i + 1] * v.value(14 + pb);
                  minX = Math.min(minX, a);
                  maxX = Math.max(maxX, a);
                  minY = Math.min(minY, b);
                  maxY = Math.max(maxY, b);
               }
            }
         }

         double scale = Math.min((double)(w - 40) / Math.max(0.1, maxX - minX), (double)(h - 28) / Math.max(0.1, maxY - minY));
         double cx = (minX + maxX) / 2.0;
         double cy = (minY + maxY) / 2.0;
         this.previewMap = new WingPlannerScreen.PreviewMap(
            scale, cx, cy, (double)x + (double)w / 2.0, (double)y + (double)h / 2.0, v.value(11 + pa), v.value(14 + pa), v.value(11 + pb), v.value(14 + pb)
         );

         for (double[] e : edges) {
            for (int i = 0; i < 4; i += 2) {
               e[i] = (double)(x + w / 2) + (e[i] - cx) * scale;
               e[i + 1] = (double)(y + h / 2) - (e[i + 1] - cy) * scale;
            }
         }

         if (this.showOutline && edges.length <= 8192) {
            double[] hits = new double[edges.length];
            double[] origin = this.previewMap.plane(0.0, 0.0);
            double[] unitX = this.previewMap.plane(1.0, 0.0);
            double[] unitY = this.previewMap.plane(0.0, 1.0);
            ArrayList<double[][]> selectedRegions = new ArrayList<>();
            for (WingPartition.Cell cell : v.partition().cells()) {
               if (!selectedParts.contains(cell.id())) continue;
               for (WingPartition.Region region : cell.regions()) {
                  double[][] planes = new double[region.planes().size()][3];
                  for (int i = 0; i < planes.length; i++) {
                     WingPartition.Plane p = region.planes().get(i);
                     planes[i][0] = p.x() * (unitX[0] - origin[0]) + p.y() * (unitX[1] - origin[1]);
                     planes[i][1] = p.x() * (unitY[0] - origin[0]) + p.y() * (unitY[1] - origin[1]);
                     planes[i][2] = p.offset() - p.x() * origin[0] - p.y() * origin[1];
                  }
                  selectedRegions.add(planes);
               }
            }

            for (int py = y + 6; py < y + h - 5; py++) {
               int count = 0;

               for (double[] e : edges) {
                  if (e[1] <= (double)py && (double)py < e[3] || e[3] <= (double)py && (double)py < e[1]) {
                     hits[count++] = e[0] + (e[2] - e[0]) * ((double)py - e[1]) / (e[3] - e[1]);
                  }
               }

               Arrays.sort(hits, 0, count);
               ArrayList<double[]> selectedIntervals = new ArrayList<>();

               for (double[][] region : selectedRegions) {
                  double lo = (double)x;
                  double hi = (double)(x + w);

                  for (double[] plane : region) {
                     double offset = plane[2] - plane[1] * ((double)py + 0.5);
                     if (Math.abs(plane[0]) < 1.0E-12) {
                        if (offset < -1.0E-7) {
                           lo = 1.0;
                           hi = 0.0;
                           break;
                        }
                     } else if (plane[0] > 0.0) {
                        hi = Math.min(hi, offset / plane[0]);
                     } else {
                        lo = Math.max(lo, offset / plane[0]);
                     }
                  }

                  if (hi > lo) {
                     selectedIntervals.add(new double[]{lo, hi});
                  }
               }

               selectedIntervals.sort(Comparator.comparingDouble(ix -> ix[0]));

               for (int i = 0; i + 1 < count; i += 2) {
                  int lo = Math.max(x, (int)Math.round(hits[i]));
                  int hi = Math.min(x + w, (int)Math.round(hits[i + 1]));
                  if (hi > lo) {
                     this.previewRuns.add(new int[]{lo, py, hi, -15057336});
                     int last = lo;

                     for (double[] interval : selectedIntervals) {
                        int a = Math.max(last, Math.max(lo, (int)Math.ceil(interval[0] - 0.5)));
                        int b = Math.min(hi, (int)Math.ceil(interval[1] - 0.5));
                        if (b > a) {
                           this.previewRuns.add(new int[]{a, py, b, -12430265});
                           last = b;
                        }
                     }
                  }
               }
            }
         }

         int[] pixels = new int[w * h];

         for (int[] run : this.previewRuns) {
            for (int px = Math.max(x, run[0]); px < Math.min(x + w, run[2]); px++) {
               if (run[1] >= y && run[1] < y + h) {
                  pixels[(run[1] - y) * w + px - x] = run[3];
               }
            }
         }

         if (this.showBlocks) {
            for (double[] ex : v.blocks()) {
               double[] a = this.previewMap.screen(ex[0], ex[1]);
               double[] b = this.previewMap.screen(ex[2], ex[3]);
               bakeLine(pixels, x, y, w, h, new double[]{a[0], a[1], b[0], b[1]}, -8153956, false);
            }
         }

         if (this.showOutline) {
            for (double[] ex : edges) {
               bakeLine(pixels, x, y, w, h, ex, -11478297, false);
            }
         }

         if (this.showParts) {
            if (v.partition().fits().size() > 1) {
               for (PlannerPayloads.FitView fit : v.partition().fits()) {
                  for (double[] ex : fit.edges()) {
                     double[] a = this.previewMap.screen(ex[0], ex[1]);
                     double[] b = this.previewMap.screen(ex[2], ex[3]);
                     bakeLine(pixels, x, y, w, h, new double[]{a[0], a[1], b[0], b[1]}, this.selectedParts.contains(fit.cell()) ? -16539 : -8475745, false);
                  }
               }
            }

            for (WingPartition.Cut cut : v.partition().cuts()) {
               double[] a = this.previewMap.screen(cut.ax(), cut.ay());
               double[] b = this.previewMap.screen(cut.bx(), cut.by());
               bakeLine(pixels, x, y, w, h, new double[]{a[0], a[1], b[0], b[1]}, -16539, true);
            }
         }

         if (this.showQuarter) {
            for (PlannerPayloads.FitView fit : v.partition().fits()) {
               for (double[] ex : fit.quarter()) {
                  double[] a = this.previewMap.screen(ex[0], ex[1]);
                  double[] b = this.previewMap.screen(ex[2], ex[3]);
                  bakeLine(pixels, x, y, w, h, new double[]{a[0], a[1], b[0], b[1]}, -30497, false);
               }

               double[] p = this.previewMap.screen(fit.meanQuarter(), fit.meanSpan());

               for (int py = (int)p[1] - 2; py <= (int)p[1] + 2; py++) {
                  for (int pxx = (int)p[0] - 2; pxx <= (int)p[0] + 2; pxx++) {
                     if (pxx >= x && pxx < x + w && py >= y && py < y + h) {
                        pixels[(py - y) * w + pxx - x] = -30497;
                     }
                  }
               }
            }
         }

         this.previewRuns.clear();

         for (int py = 0; py < h; py++) {
            int pxxx = 0;

            while (pxxx < w) {
               int colour = pixels[py * w + pxxx];
               int end = pxxx + 1;

               while (end < w && pixels[py * w + end] == colour) {
                  end++;
               }

               if (colour != 0) {
                  this.previewRuns.add(new int[]{x + pxxx, y + py, x + end, colour});
               }

               pxxx = end;
            }
         }
      }
   }

   private static void bakeLine(int[] pixels, int x, int y, int w, int h, double[] e, int colour, boolean dashed) {
      int steps = Math.max(1, (int)Math.ceil(Math.max(Math.abs(e[2] - e[0]), Math.abs(e[3] - e[1]))));

      for (int i = 0; i <= steps; i++) {
         if (!dashed || i % 7 < 4) {
            int px = (int)Math.round(e[0] + (e[2] - e[0]) * (double)i / (double)steps) - x;
            int py = (int)Math.round(e[1] + (e[3] - e[1]) * (double)i / (double)steps) - y;
            if (px >= 0 && px < w && py >= 0 && py < h) {
               pixels[py * w + px] = colour;
            }
         }
      }
   }

   private static void dashed(GuiGraphics g, double ax, double ay, double bx, double by, int color) {
      pixelLine(g, ax, ay, bx, by, color, true);
   }

   private static void line(GuiGraphics g, double ax, double ay, double bx, double by, int color) {
      pixelLine(g, ax, ay, bx, by, color, false);
   }

   private static void pixelLine(GuiGraphics g, double ax, double ay, double bx, double by, int color, boolean dashed) {
      int steps = Math.max(1, (int)Math.ceil(Math.max(Math.abs(bx - ax), Math.abs(by - ay))));
      boolean horizontal = Math.abs(bx - ax) >= Math.abs(by - ay);
      boolean active = false;
      int loX = 0;
      int hiX = 0;
      int loY = 0;
      int hiY = 0;

      for (int i = 0; i <= steps + 1; i++) {
         boolean draw = i <= steps && (!dashed || i % 7 < 4);
         int x = (int)Math.round(ax + (bx - ax) * (double)Math.min(i, steps) / (double)steps);
         int y = (int)Math.round(ay + (by - ay) * (double)Math.min(i, steps) / (double)steps);
         if (active && (!draw || (horizontal ? y != loY : x != loX))) {
            g.fill(loX, loY, hiX + 1, hiY + 1, color);
            active = false;
         }

         if (draw) {
            if (!active) {
               hiX = x;
               loX = x;
               hiY = y;
               loY = y;
               active = true;
            } else {
               loX = Math.min(loX, x);
               hiX = Math.max(hiX, x);
               loY = Math.min(loY, y);
               hiY = Math.max(hiY, y);
            }
         }
      }
   }

   private double vx(double x) {
      return this.viewport.localX(x);
   }

   private double vy(double y) {
      return this.viewport.localY(y);
   }

   public boolean mouseClicked(double x, double y, int button) {
      double px = this.vx(x);
      double py = this.vy(y);
      if (previewMode.visible && previewMode.mouseClicked(px, py, button)) return true;
      if (preview3d && previewInput(px, py)) {
         if (button == 0) orbitDrag = true;
         if (button == 1) orbitPreview.reset();
         return true;
      }
      if (!naming && !records && button == 0) {
         for (var toolbar : toolbarButtons) {
            if (toolbar.mouseClicked(px, py, button)) return true;
         }
         if (hasDirectory() && rootStrip(px, py)) {
            clearSelection();
            refresh();
            return true;
         }
         if (!splitting && view != null && inRows(px, py)) {
            int index = wingScroll + (int)((py - LIST_TOP) / ROW_HEIGHT);
            if (index >= rowCount()) return true;
            if (hasDirectory()) {
               var item = directoryRows.get(index);
               var row = item.row();
               int indent = rowIndent(item);
               if ((row.folder() || directoryParents.contains(row.id())) && px >= indent - 1 && px < indent + 9) {
                  folderEdit(4, row.id(), WingDirectory.ROOT, "");
               } else if (hasControlDown() && !row.folder()) {
                  selectMergeTarget(row.id());
               } else if (row.locked()) {
                  selectDirectoryRow(row);
               } else {
                  pressedRow = row;
                  rowPressX = px;
                  rowPressY = py;
                  dragRevision = directory.revision();
               }
            } else {
               var row = view.rows().get(index);
               if (hasControlDown()) selectMergeTarget(row.id());
               else selectWingRow(row.id());
            }
            return true;
         }
      }

      if (this.naming) {
         if (saveName.mouseClicked(px, py, button)
             || cancelName.mouseClicked(px, py, button)) return true;
         if (nameField.isMouseOver(px, py)) super.mouseClicked(px, py, button);
         return true;
      } else if (this.records) {
         this.recordsButton.mouseClicked(px, py, button);
         return true;
      }
      if (!splitting && super.mouseClicked(px, py, button)) return true;
      if (!preview3d && button == 0 && px >= 146 && px < 407 && py >= 51 && py < 157) {
         return clickPlanform(px, py, minecraft != null && hasControlDown());
      }
      return splitting;
   }

   private boolean clickPlanform(double px, double py, boolean extend) {
      var v = selectedWingView();
      if (preview3d || v == null || !v.enabled() || v.pending()) return false;
      if (previewView != v || previewMap == null) {
         buildPreview(v);
         previewView = v;
      }
      if (previewMap == null || previewEdges.length == 0) return false;
      double[] point = previewMap.plane(px, py);
      if (!Double.isFinite(point[0]) || !Double.isFinite(point[1])) return false;
      if (splitting && selectedParts.size() == 1) {
         double station = Math.clamp(point[1], spanMin, spanMax);
         partition(0, selectedParts.getFirst(), PlannerPayloads.NONE, chordMin - 1, station, chordMax + 1, station);
         return true;
      }

      if (inside(v.edges(), point[0], point[1])) {
         for (var cell : v.partition().cells()) {
            if (cell.contains(point[0], point[1])) {
               selectPart(cell.id(), extend);
               return true;
            }
         }
      }
      for (var fit : v.partition().fits()) {
         if (inside(fit.edges(), point[0], point[1])) {
            selectPart(fit.cell(), extend);
            return true;
         }
      }
      return false;
   }

   private void selectPart(UUID id, boolean extend) {
      if (!extend) selectedParts.clear();
      if (!extend || !selectedParts.remove(id)) {
         if (selectedParts.size() == 2) selectedParts.removeFirst();
         selectedParts.add(id);
      }
      previewKey = null;
      refresh();
   }

   private void stepPart(PlannerPayloads.View wing, int step) {
      var cells = wing.partition().cells();
      if (cells.isEmpty()) return;
      int index = 0;
      while (index < cells.size() - 1 && !selectedParts.contains(cells.get(index).id())) index++;
      selectPart(cells.get(Math.floorMod(index + step, cells.size())).id(), false);
   }

   private boolean canCreateGroup() {
      if (!hasDirectory()) return false;
      if (selectedNode == null) return true;
      return groupSelected && directoryRows.stream().anyMatch(item ->
         item.depth() == 0 && item.row().id().equals(selectedNode));
   }

   private void selectMergeTarget(UUID id) {
      var wing = selectedWingView();
      if (wing == null || id.equals(wing.wing())) return;
      mergeTarget = id.equals(mergeTarget) ? null : id;
      refresh();
   }

   private void clearSelection() {
      selectedNode = null;
      groupSelected = false;
      mergeTarget = null;
      selectedParts.clear();
      splitting = false;
      fitOptions = false;
      cellOptions = false;
      previewMap = null;
      previewKey = null;
      setPreview3d(false);
      if (naming) closeNameInput();
   }

   private void selectDirectoryRow(WingDirectory.Row row) {
      if (!row.folder()) {
         selectWingRow(row.id());
         return;
      }
      boolean same = row.id().equals(selectedNode);
      clearSelection();
      if (!same) {
         selectedNode = row.id();
         groupSelected = true;
      }
      refresh();
   }

   private void selectWingRow(UUID id) {
      boolean same = id.equals(selectedNode);
      boolean orbit = preview3d;
      clearSelection();
      if (!same) {
         selectedNode = id;
         preview3d = orbit;
         if (!id.equals(view.wing())) {
            if (hasDirectory()) folderEdit(9, id, WingDirectory.ROOT, "");
            else {
               int index = view.wings().indexOf(id);
               if (index >= 0) PacketDistributor.sendToServer(new PlannerScreenSession.Command(request, view.token(), 200 + index));
            }
         }
      }
      refresh();
      syncPreview();
   }

   private void closeNameInput() {
      naming = false;
      setFocused(null);
      if (nameField != null) nameField.visible = saveName.visible = cancelName.visible = false;
   }

   private static void drawWingIcon(GuiGraphics g, int x, int y, PlannerPayloads.WingIcon icon) {
      switch (icon) {
         case INTEGRATED -> g.fill(x + 1, y + 5, x + 9, y + 13, 0xffef716b);
         case SYMMETRIC -> g.fill(x, y + 7, x + 11, y + 12, 0xfff2a35e);
         case BLADE -> {
            line(g, x, y + 12, x + 10, y + 6, 0xff77d39c);
            line(g, x + 2, y + 4, x + 8, y + 14, 0xff77d39c);
         }
         default -> {
            for (int j = 0; j < 10; j++) {
               int top = y + 10 - j / 3;
               g.fill(x + j, top, x + j + 1, top + 3, 0xff57c6d7);
            }
         }
      }
   }

   private static void drawFolderArrow(GuiGraphics g, int x, int y, boolean collapsed) {
      int tint = 0xffaac1cd;
      if (collapsed) {
         line(g, x + 2, y + 6, x + 5, y + 9, tint);
         line(g, x + 5, y + 9, x + 2, y + 12, tint);
      } else {
         line(g, x + 1, y + 7, x + 4, y + 10, tint);
         line(g, x + 4, y + 10, x + 7, y + 7, tint);
      }
   }

   private static boolean inside(double[][] edges, double x, double y) {
      boolean inside = false;

      for (double[] e : edges) {
         if (e[1] <= y && y < e[3] || e[3] <= y && y < e[1]) {
            double hit = e[0] + (e[2] - e[0]) * (y - e[1]) / (e[3] - e[1]);
            if (hit > x) {
               inside = !inside;
            }
         }
      }

      return inside;
   }

   public boolean mouseReleased(double x, double y, int button) {
      if (button == 0 && pressedRow != null) {
         var source = pressedRow;
         var drop = dropAt(vx(x), vy(y));
         boolean clicked = !draggingRow && inRows(vx(x), vy(y));
         clearDrag();
         if (drop != null) folderEdit(drop.operation(), source.id(), drop.target(), "");
         else if (clicked) selectDirectoryRow(source);
         return true;
      }
      if (button == 0 && orbitDrag) {
         orbitDrag = false;
         return true;
      }
      return this.modal() ? true : super.mouseReleased(this.vx(x), this.vy(y), button);
   }

   public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
      if (button == 0 && pressedRow != null) {
         if (Math.hypot(vx(x) - rowPressX, vy(y) - rowPressY) >= 3) draggingRow = true;
         return true;
      }
      if (button == 0 && orbitDrag) {
         orbitPreview.orbit(dx / viewport.scale(), dy / viewport.scale());
         return true;
      }
      return this.modal() ? true : super.mouseDragged(this.vx(x), this.vy(y), button, dx / this.viewport.scale(), dy / this.viewport.scale());
   }

   public void mouseMoved(double x, double y) {
      super.mouseMoved(this.vx(x), this.vy(y));
   }

   public boolean mouseScrolled(double x, double y, double dx, double dy) {
      double px = this.vx(x);
      double py = this.vy(y);
      if (preview3d && previewInput(px, py)) {
         orbitPreview.zoom(dy);
         return true;
      }
      PlannerPayloads.View v = this.view;
      int step = dy < 0.0 ? 1 : -1;
      if (this.records) {
         if (v != null && PlannerLayout.PREVIEW.contains(px, py)) {
            this.recordScroll = Math.max(0, Math.min(Math.max(0, v.missing().size() - 4), this.recordScroll + step));
         }

         return true;
      } else if (v != null && !this.naming && DIRECTORY_PANEL.contains(px, py)) {
         this.wingScroll = Math.clamp(this.wingScroll + step, 0, Math.max(0, rowCount() - VISIBLE_ROWS));
         this.refresh();
         return true;
      } else if (PlannerLayout.MEASURE.contains(px, py)) {
         this.measureScroll = Math.max(0, Math.min(30, this.measureScroll + step));
         return true;
      } else {
         return super.mouseScrolled(px, py, dx, dy);
      }
   }

   public boolean keyPressed(int key, int scan, int modifiers) {
      if (this.splitting && key == 256) {
         this.splitting = false;
         this.cutStart = null;
         return true;
      } else if (this.naming && (key == 257 || key == 335)) {
         this.action(95);
         return true;
      } else if (this.naming && key == 256) {
         this.action(96);
         return true;
      } else if (key == 256 && pressedRow != null) {
         clearDrag();
         return true;
      } else if (!naming && !records && hasControlDown() && (key == 90 || key == 89)) {
         boolean redo = key == 89 || hasShiftDown();
         if ((redo ? redoButton : undoButton).active) action(redo ? 87 : 86);
         return true;
      } else if (this.naming) {
         return super.keyPressed(key, scan, modifiers);
      } else if (this.modal()) {
         if (key == 256) {
            if (this.records) {
               this.action(98);
            } else if (this.fitOptions) {
               this.action(93);
            } else if (this.cellOptions) {
               this.action(89);
            }
         }

         return true;

      } else {
         return super.keyPressed(key, scan, modifiers);
      }
   }

   public boolean charTyped(char character, int modifiers) {
      return naming ? super.charTyped(character, modifiers) : modal() || super.charTyped(character, modifiers);
   }

   private boolean previewInput(double x, double y) {
      return selectedWingView() != null && !naming && !records && !splitting && x >= 146 && x < 407 && y >= 51 && y < 157;
   }

   private boolean modal() {
      return this.naming || this.records || this.splitting || this.fitOptions || this.cellOptions;
   }

   public boolean isPauseScreen() {
      return false;
   }

   private static record PreviewMap(double scale, double cx, double cy, double x, double y, double fa, double sa, double fb, double sb) {
      double[] screen(double c, double s) {
         return new double[]{this.x + (this.fa * c + this.sa * s - this.cx) * this.scale, this.y - (this.fb * c + this.sb * s - this.cy) * this.scale};
      }

      double[] plane(double px, double py) {
         double a = (px - this.x) / this.scale + this.cx;
         double b = -(py - this.y) / this.scale + this.cy;
         double det = this.fa * this.sb - this.sa * this.fb;
         return new double[]{(a * this.sb - b * this.sa) / det, (this.fa * b - this.fb * a) / det};
      }
   }
}
