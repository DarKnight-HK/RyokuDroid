import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'canvas.dart';
import 'cc_overlay.dart';
import 'control.dart';
import 'crop.dart';
import 'edit.dart';
import 'faces.dart';
import 'launcher.dart';
import 'lock.dart';
import 'native.dart';
import 'settings.dart';
import 'settings_page.dart';
import 'setup.dart';
import 'icons.dart';
import 'theme.dart';
import 'vault.dart';
import 'walls.dart';
import 'widgets.dart';

/// No system status bar (ryoku draws its own); gesture navigation stays live
/// over a transparent background so home, back and recents work first time.
/// Bars are configured natively (Natives.edgeToEdge); calling Flutter's
/// setEnabledSystemUIMode would overwrite that with legacy flags.
void immersive() {}

Future<void> _boot() async {
  WidgetsFlutterBinding.ensureInitialized();
  immersive();
  SystemChrome.setSystemUIOverlayStyle(
    const SystemUiOverlayStyle(
      statusBarColor: Colors.transparent,
      systemNavigationBarColor: Colors.transparent,
      systemNavigationBarContrastEnforced: false,
      statusBarIconBrightness: Brightness.light,
    ),
  );
  // a launcher must never hold full-res copies of every image it ever showed
  PaintingBinding.instance.imageCache.maximumSizeBytes = 48 << 20;
  await Store.load();
  Clock.start();
}

void main() async {
  await _boot();
  runApp(const Shell(child: Home()));
}

@pragma('vm:entry-point')
void ccMain() async {
  await _boot();
  runApp(const Shell(child: CcOverlay()));
}

@pragma('vm:entry-point')
void lockMain() async {
  await _boot();
  runApp(const Shell(child: LockScreen()));
}

/// MaterialApp + live palette and theme from the store.
class Shell extends StatefulWidget {
  const Shell({super.key, required this.child});
  final Widget child;

  @override
  State<Shell> createState() => _ShellState();
}

class _ShellState extends State<Shell> {
  UiTheme? _theme;

  /// The look changed: every widget builds once more (const ones too), so
  /// text and marks pick it up in place, without losing pages or state.
  void _restyle() {
    void all(Element e) {
      e.markNeedsBuild();
      e.visitChildren(all);
    }

    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) (context as Element).visitChildren(all);
    });
  }

  @override
  Widget build(BuildContext context) {
    final child = widget.child;
    return ValueListenableBuilder(
      valueListenable: Store.cfg,
      builder: (_, c, _) {
        R.look = c.look;
        if (_theme != null && _theme != c.theme) _restyle();
        _theme = c.theme;
        return PalScope(
        pal: c.pal,
        child: MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: ThemeData(
            brightness: Brightness.dark,
            scaffoldBackgroundColor: c.pal.bg,
            fontFamily: c.look.mono ? 'Mono' : 'sans-serif',
            fontFamilyFallback: const ['Mono', 'Jp'],
            colorScheme: ColorScheme.dark(primary: c.pal.primary, surface: c.pal.bg, onSurface: c.pal.fg),
            textSelectionTheme: TextSelectionThemeData(
              cursorColor: c.pal.primary,
              selectionColor: c.pal.primary.withValues(alpha: 0.35),
            ),
            splashFactory: NoSplash.splashFactory,
            // the platform's own page motion (Android 14+ fade-forwards), not a custom one
            pageTransitionsTheme: const PageTransitionsTheme(
              builders: {TargetPlatform.android: FadeForwardsPageTransitionsBuilder()},
            ),
          ),
          builder: (ctx, w) => Listener(
            // where the finger went down: app launches grow out of that spot
            onPointerDown: (e) => Native.lastTouch = e.position,
            behavior: HitTestBehavior.translucent,
            child: MediaQuery(
              data: MediaQuery.of(ctx).copyWith(textScaler: TextScaler.linear(c.textScale)),
              child: w!,
            ),
          ),
          home: child,
        ),
      );
      },
    );
  }
}

/// Minimal battery: outline cell with a proportional fill, tinted by state.
class _BatteryGlyph extends StatelessWidget {
  const _BatteryGlyph({required this.level, required this.charging, required this.pal});
  final int level;
  final bool charging;
  final Pal pal;

  @override
  Widget build(BuildContext context) {
    final c = level <= 15 && !charging ? pal.urgent : (charging ? pal.primary : pal.fg);
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Container(
          width: 20,
          height: 10,
          padding: const EdgeInsets.all(1.5),
          decoration: BoxDecoration(
            border: Border.all(color: c.withValues(alpha: 0.7), width: 1),
            borderRadius: BorderRadius.circular(2.5),
          ),
          alignment: Alignment.centerLeft,
          child: FractionallySizedBox(
            widthFactor: (level / 100).clamp(0.05, 1.0),
            child: Container(
              decoration: BoxDecoration(color: c, borderRadius: BorderRadius.circular(1)),
            ),
          ),
        ),
        Container(width: 1.5, height: 4, color: c.withValues(alpha: 0.7)),
        if (charging)
          Padding(
            padding: const EdgeInsets.only(left: 3),
            child: Text('󱐋', style: R.mono(10, color: c)),
          ),
      ],
    );
  }
}

/// Catches every touch on a panel, including its empty areas, so nothing
/// falls through to the home screen underneath.
class _Absorb extends StatelessWidget {
  const _Absorb({required this.child});
  final Widget child;
  @override
  Widget build(BuildContext context) => GestureDetector(behavior: HitTestBehavior.opaque, onTap: () {}, child: child);
}

const _kanjiNum = ['一', '二', '三', '四', '五', '六'];

class Home extends StatefulWidget {
  const Home({super.key});
  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> with TickerProviderStateMixin, WidgetsBindingObserver {
  Timer? _lockTimer;
  final battery = ValueNotifier<(int, bool)>((0, false));
  final net = ValueNotifier<(String, int)>(('none', 0));
  final cell = ValueNotifier<(List<Sim>, List<String>)>((const [], const []));
  final page = ValueNotifier<double>(0); // fractional workspace position
  final pager = PageController();
  List<App> apps = [];
  Map<String, App> byPkg = {};
  List<String> pinned = [];
  List<String> hidden = [];
  List<String> recent = [];
  Map<String, int> freq = {};
  List<List<String>> ws = [[]]; // workspaces after the main one

  // drawer: 0 closed → 1 open, driven directly by the finger
  late final AnimationController sheet = AnimationController(vsync: this, duration: const Duration(milliseconds: 260));
  final launcherKey = GlobalKey<LauncherState>();

  // control center: 0 closed → 1 open, pulled down from the top
  late final AnimationController cc = AnimationController(vsync: this, duration: const Duration(milliseconds: 260))
    ..addStatusListener(_ccStatus);
  final ccKey = GlobalKey<ControlCenterState>();
  bool _ccLive = false;
  int _dragDir = 0; // which panel the current home drag drives: -1 drawer, 1 control center

  // edit mode: icons jiggle, drag to rearrange, clock movable. The wobble
  // controller only runs while editing.
  bool editing = false;
  late final AnimationController wobble = AnimationController(vsync: this, duration: const Duration(milliseconds: 260))
    ..value = 0.5;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    Store.migrateDepth();
    Store.migrateLum();
    Native.on('home', _homePressed);
    // first launch: walk through the permissions once (Settings has it after)
    Store.tip('setup', times: 1).then((first) {
      if (!first || !mounted) return;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) Navigator.of(context).push(MaterialPageRoute(builder: (_) => const SetupPage(firstRun: true)));
      });
    });
    // the drawer or the control center fully open hides the whole scene
    void covered() => Parallax.hold(#panels, sheet.value >= 1 || cc.value >= 1);
    sheet.addListener(covered);
    cc.addListener(covered);
    // the stock shade got pulled over home and was put away: show ours instead
    // (unless it is already open or following the finger)
    Native.on('ccPull', () {
      if (!mounted || cc.isAnimating || cc.value > 0 || _dragDir != 0 || editing) return;
      HapticFeedback.lightImpact();
      springTo(cc, 1);
    });
    Native.onHide = (pkgs) async {
      final h = await Store.hidden();
      await Store.setHidden({...h, ...pkgs}.toList());
      _refresh();
    };
    Vault.load();
    pager.addListener(_onPage);
    Parallax.start();
    _refresh();
    // walls set before the blur existed get their backdrop made once
    final c = Store.cfg.value;
    if (c.wall != null && c.blur == null) Store.setWall(c);
    Clock.now.addListener(_battery); // battery rides the minute tick, no extra timer
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    Clock.now.removeListener(_battery);
    pager.removeListener(_onPage);
    pager.dispose();
    sheet.dispose();
    cc.dispose();
    wobble.dispose();
    canvas.dispose();
    battery.dispose();
    net.dispose();
    cell.dispose();
    page.dispose();
    super.dispose();
  }

  void _onPage() => page.value = pager.hasClients ? (pager.page ?? 0) : 0;

  /// Home key: close drawer, else go back to the main workspace.
  void _homePressed() {
    if (editing) return _exitEdit();
    if (cc.value > 0) return closeCc();
    if (sheet.value > 0) return closeSheet();
    Navigator.of(context).popUntil((r) => r.isFirst);
    if (pager.hasClients && (pager.page ?? 0) > 0) {
      pager.animateToPage(0, duration: const Duration(milliseconds: 320), curve: Curves.easeOutCubic);
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    switch (s) {
      case AppLifecycleState.resumed:
        immersive(); // other apps may have changed the bar mode
        Clock.start();
        Parallax.start();
        _refresh();
      case AppLifecycleState.paused || AppLifecycleState.hidden:
        Clock.stop();
        Parallax.stop(); // no sensor, no timers while another app is up
        closeSheet(instant: true);
        closeCc(instant: true);
      default:
    }
  }

  Future<void> _battery() async {
    Live.refresh();
    final b = await Native.battery();
    final n = await Native.net();
    final c = await Native.cell();
    if (!mounted) return;
    battery.value = b;
    net.value = n;
    cell.value = c;
  }

  int _appsVersion = -1;

  Future<void> _refresh() async {
    _battery();
    // icons cross the channel only when a package changed; otherwise the
    // already-decoded images stay in place
    final v = await Native.appsVersion();
    final list = [...(v == _appsVersion ? apps : await Native.apps())];
    _appsVersion = v;
    // the user's renames, and the A–Z order they make
    final cfg = Store.cfg.value;
    for (final a in list) {
      a.label = cfg.iconLabel(a.pkg) ?? a.sysLabel;
    }
    list.sort((a, b) => a.label.toLowerCase().compareTo(b.label.toLowerCase()));
    var pins = await Store.pins();
    final hid = await Store.hidden();
    final rec = await Store.recents();
    final fq = await Store.freq();
    final w = await Store.workspaces();
    if (pins.isEmpty) pins = _defaultPins(list);
    if (!mounted) return;
    final map = {for (final a in list) a.pkg: a};
    setState(() {
      apps = list;
      byPkg = map;
      hidden = hid;
      recent = rec.where(map.containsKey).toList();
      freq = fq;
      pinned = pins.where(map.containsKey).toList();
      ws = [for (final x in w) x.where(map.containsKey).toList()];
      if (ws.isEmpty) ws = [[]];
    });
  }

  List<String> _defaultPins(List<App> list) {
    const guesses = ['dialer', 'messag', 'camera', 'chrome', 'browser', 'termux'];
    final out = <String>[];
    for (final g in guesses) {
      final hit = list.where((a) => a.pkg.contains(g) && !out.contains(a.pkg)).firstOrNull;
      if (hit != null) out.add(hit.pkg);
      if (out.length == 4) break;
    }
    return out;
  }

  void togglePin(App a) {
    setState(() {
      if (pinned.contains(a.pkg)) {
        pinned.remove(a.pkg);
      } else if (pinned.length < 5) {
        pinned.add(a.pkg);
      }
    });
    Store.setPins(pinned);
  }

  void toggleHidden(App a) {
    setState(() {
      hidden.contains(a.pkg) ? hidden.remove(a.pkg) : hidden.add(a.pkg);
      recent.remove(a.pkg);
    });
    Store.setHidden(hidden);
    Store.setRecents(recent);
  }

  /// Put an app on workspace [i] (1-based page), removing it from others.
  void sendTo(App a, int i) {
    setState(() {
      for (final w in ws) {
        w.remove(a.pkg);
      }
      while (ws.length < i) {
        ws.add([]);
      }
      ws[i - 1].add(a.pkg);
    });
    Store.setWorkspaces(ws);
  }

  void removeFromWorkspace(App a) {
    setState(() {
      for (final w in ws) {
        w.remove(a.pkg);
      }
    });
    Store.setWorkspaces(ws);
  }

  void addWorkspace() {
    if (ws.length >= 5) return;
    setState(() => ws.add([]));
    Store.setWorkspaces(ws);
  }

  void removeWorkspace(int i) {
    setState(() {
      ws.removeAt(i - 1);
      if (ws.isEmpty) ws = [[]];
    });
    Store.setWorkspaces(ws);
  }

  // ------------------------------------------------------------- drawer

  void openSheet() {
    HapticFeedback.lightImpact();
    springTo(sheet, 1);
  }

  void closeSheet({bool instant = false, double velocity = 0}) {
    launcherKey.currentState?.reset();
    FocusManager.instance.primaryFocus?.unfocus();
    instant ? sheet.value = 0 : springTo(sheet, 0, velocity: velocity);
  }

  /// finger drag in pixels (positive = down) → sheet position
  void _drag(double dy) {
    final h = MediaQuery.sizeOf(context).height;
    sheet.value = (sheet.value - dy / (h * 0.6)).clamp(0.0, 1.0);
  }

  void _settle(double velocity) {
    final v = -velocity / (MediaQuery.sizeOf(context).height * 0.6); // px/s → sheet units/s
    if (velocity < -300 || (velocity.abs() <= 300 && sheet.value > 0.5)) {
      if (sheet.value < 1) HapticFeedback.lightImpact();
      springTo(sheet, 1, velocity: v);
    } else {
      closeSheet(velocity: v);
    }
  }

  final _taps = TapCounter();

  void _launch(App a) {
    HapticFeedback.selectionClick();
    Native.launch(a.pkg);
    recent
      ..remove(a.pkg)
      ..insert(0, a.pkg);
    if (recent.length > 8) recent.removeLast();
    Store.setRecents(recent);
    freq[a.pkg] = (freq[a.pkg] ?? 0) + 1;
    Store.setFreq(freq);
  }

  // ------------------------------------------------------------- control center

  void _ccStatus(AnimationStatus s) {
    // a picture of the open panel, to hide the stock shade if it slides over home
    if (s == AnimationStatus.completed) Native.ccSnap(true);
    if (s == AnimationStatus.dismissed) Native.ccSnap(false);
    if (s == AnimationStatus.dismissed && _ccLive) {
      _ccLive = false;
      ccKey.currentState?.close(); // stop listening, drop media art
    }
  }

  void _ccStart() {
    if (_ccLive) return;
    _ccLive = true;
    WidgetsBinding.instance.addPostFrameCallback((_) => ccKey.currentState?.open());
  }

  void openCc() {
    HapticFeedback.lightImpact();
    _ccStart();
    springTo(cc, 1);
  }

  void closeCc({bool instant = false, double velocity = 0}) =>
      instant ? cc.value = 0 : springTo(cc, 0, velocity: velocity);

  void _ccDrag(double dy) {
    _ccStart();
    final h = MediaQuery.sizeOf(context).height;
    cc.value = (cc.value + dy / (h * 0.6)).clamp(0.0, 1.0);
  }

  void _ccSettle(double velocity) {
    final v = velocity / (MediaQuery.sizeOf(context).height * 0.6);
    if (velocity > 300 || (velocity.abs() <= 300 && cc.value > 0.5)) {
      if (cc.value < 1) HapticFeedback.lightImpact();
      springTo(cc, 1, velocity: v);
    } else {
      closeCc(velocity: v);
    }
  }

  /// Let go after pushing the open panel up: a fifth of the way, or any
  /// upward flick, puts it away (a sheet, not a door that needs a shove).
  void _ccPushed(double velocity) {
    final v = velocity / (MediaQuery.sizeOf(context).height * 0.6);
    if (velocity < -250 || (velocity <= 300 && cc.value < 0.8)) {
      closeCc(velocity: v);
    } else {
      springTo(cc, 1, velocity: v);
    }
  }

  /// A vault gesture matched: ask for the secret, then show hidden apps.
  Future<void> _openVault() async {
    if (_vaultOpen) return;
    _vaultOpen = true;
    closeSheet(instant: true);
    closeCc(instant: true);
    if (await askSecret(context) && mounted) {
      await Navigator.of(context).push(
        PageRouteBuilder(
          pageBuilder: (_, a, _) => FadeTransition(opacity: a, child: const VaultPage()),
        ),
      );
    }
    _vaultOpen = false;
    _refresh();
  }

  bool _vaultOpen = false;

  void _enterEdit() {
    if (editing) return;
    HapticFeedback.heavyImpact();
    setState(() => editing = true);
    wobble.repeat(reverse: true);
  }

  void _exitEdit() {
    if (!editing) return;
    canvas.sel = null;
    wobble
      ..stop()
      ..value = 0.5;
    setState(() => editing = false);
  }

  /// Move [pkg] into the dock (list 0) or workspace [list], before [before].
  void _place(String pkg, {required int list, String? before}) {
    if (list == 0 && !pinned.contains(pkg) && pinned.length >= 5) {
      HapticFeedback.heavyImpact(); // dock is full
      return;
    }
    HapticFeedback.selectionClick();
    setState(() {
      pinned.remove(pkg);
      for (final w in ws) {
        w.remove(pkg);
      }
      while (list > 0 && ws.length < list) {
        ws.add([]);
      }
      final target = list == 0 ? pinned : ws[list - 1];
      final i = before == null ? -1 : target.indexOf(before);
      i < 0 ? target.add(pkg) : target.insert(i, pkg);
    });
    Store.setPins(pinned);
    Store.setWorkspaces(ws);
  }

  Future<void> _addTo(int list) async {
    final taken = {...pinned, for (final w in ws) ...w};
    final a = await pickApp(context, [
      for (final x in apps)
        if (!hidden.contains(x.pkg) && !taken.contains(x.pkg)) x,
    ]);
    if (a != null) _place(a.pkg, list: list);
  }

  /// In edit mode an icon jiggles, drags, accepts drops and shows "−".
  Widget _editable(App a, int list, int index, Widget child) {
    final tile = Jiggle(
      wobble: wobble,
      index: index,
      onRemove: () => list == 0 ? togglePin(a) : removeFromWorkspace(a),
      child: child,
    );
    return DragTarget<String>(
      onWillAcceptWithDetails: (d) => d.data != a.pkg,
      onAcceptWithDetails: (d) => _place(d.data, list: list, before: a.pkg),
      builder: (_, cand, _) => LongPressDraggable<String>(
        data: a.pkg,
        delay: const Duration(milliseconds: 120),
        hapticFeedbackOnStart: true,
        feedback: AppIcon(app: a, size: 58),
        childWhenDragging: Opacity(opacity: 0.25, child: child),
        child: AnimatedScale(scale: cand.isEmpty ? 1 : 0.82, duration: const Duration(milliseconds: 120), child: tile),
      ),
    );
  }

  void _push(Widget page) {
    final route = PageRouteBuilder(pageBuilder: (_, a, _) => FadeTransition(opacity: a, child: page));
    _covered(route);
    Navigator.of(context).push(route).then((_) => _refresh());
  }

  /// A full page over home: the scene under it stops its parallax (sensor and
  /// frames) once the page is fully in, and starts again as it leaves.
  void _covered(ModalRoute route) {
    void sync() => Parallax.hold(route, route.animation?.status == AnimationStatus.completed);
    route.animation?.addListener(sync);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      route.animation?.addStatusListener((_) => sync());
      sync();
    });
    route.popped.then((_) => Parallax.hold(route, false));
  }

  void _openSettings() {
    HapticFeedback.heavyImpact();
    final route = PageRouteBuilder(
      transitionDuration: const Duration(milliseconds: 220),
      pageBuilder: (_, a, _) => FadeTransition(opacity: a, child: const SettingsPage()),
    );
    _covered(route);
    Navigator.of(context)
        .push(route)
        .then((_) => _refresh()); // hidden list may have changed
  }

  /// Long-press menu for an app: ryoku panel, thumb-height targets.
  void appMenu(App a, {int? onWorkspace}) {
    final p = Store.cfg.value.pal;
    HapticFeedback.mediumImpact();
    showModalBottomSheet(
      context: context,
      backgroundColor: Colors.transparent,
      barrierColor: p.bg.withValues(alpha: 0.5),
      builder: (ctx) {
        Widget item(String glyph, String label, VoidCallback on) => InkWell(
          onTap: () {
            Navigator.pop(ctx);
            on();
          },
          child: Padding(
            padding: const EdgeInsets.symmetric(vertical: 14),
            child: Row(
              children: [
                SizedBox(
                  width: 32,
                  child: Mark(glyph, size: 16, color: p.primary),
                ),
                Text(R.look.mono ? label : label[0].toUpperCase() + label.substring(1), style: R.mono(14, color: p.fg)),
              ],
            ),
          ),
        );
        return Padding(
          padding: EdgeInsets.fromLTRB(14, 0, 14, MediaQuery.paddingOf(ctx).bottom + 14),
          child: Panel(
            alpha: 0.94,
            padding: const EdgeInsets.fromLTRB(16, 16, 16, 6),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    AppIcon(app: a, size: 34),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Text(
                        a.label,
                        style: R.mono(15, color: p.fg, w: FontWeight.w700),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                item('力', pinned.contains(a.pkg) ? 'unpin from dock' : 'pin to dock', () => togglePin(a)),
                const SizedBox(height: 2),
                Text('SEND TO WORKSPACE', style: R.eyebrow(p.muted)),
                const SizedBox(height: 8),
                Row(
                  children: [
                    for (var i = 1; i <= ws.length + (ws.length < 5 ? 1 : 0); i++)
                      Padding(
                        padding: const EdgeInsets.only(right: 8),
                        child: GestureDetector(
                          onTap: () {
                            Navigator.pop(ctx);
                            sendTo(a, i);
                          },
                          child: Container(
                            width: 44,
                            height: 44,
                            alignment: Alignment.center,
                            decoration: BoxDecoration(
                              color: p.primary.withValues(alpha: i == onWorkspace ? R.selectedFill : 0.04),
                              border: Border.all(color: i == onWorkspace ? p.primary : p.muted.withValues(alpha: 0.35)),
                              borderRadius: BorderRadius.circular(R.radius - 2),
                            ),
                            child: Text(
                              i <= ws.length ? '${i + 1}' : '+',
                              style: R.mono(15, color: p.fg, w: FontWeight.w700),
                            ),
                          ),
                        ),
                      ),
                  ],
                ),
                const SizedBox(height: 4),
                if (onWorkspace != null) item('外', 'remove from workspace', () => removeFromWorkspace(a)),
                item('隠', 'hide from drawer', () => toggleHidden(a)),
                item('絵', 'edit icon', () => editIcon(context, a, _refresh)),
                item('情', 'app info', () => Native.info(a.pkg)),
              ],
            ),
          ),
        );
      },
    );
  }

  // ------------------------------------------------------------- build

  @override
  Widget build(BuildContext context) {
    final size = MediaQuery.sizeOf(context);
    final anyPanel = AnimationMax<double>(sheet, cc);
    final visible = [
      for (final a in apps)
        if (!hidden.contains(a.pkg)) a,
    ];
    final pages = 1 + ws.length;

    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (_, _) => _homePressed(),
      child: Scaffold(
        resizeToAvoidBottomInset: false,
        body: ValueListenableBuilder(
          valueListenable: Store.cfg,
          builder: (context, cfg, _) => VaultGestures(
            onTrigger: _openVault,
            child: Listener(
              // a third tap means it was the vault's triple tap, not a lock
              onPointerDown: (_) => _lockTimer?.cancel(),
              child: GestureDetector(
                behavior: HitTestBehavior.opaque,
                // Plain taps only: a double-tap recognizer here would hold the
                // arena and delay every icon tap below it by ~300ms.
                onTapUp: (d) {
                  if (editing) return _exitEdit();
                  if (!cfg.tapLock || !_taps.tap(d.globalPosition)) return;
                  _lockTimer?.cancel();
                  _lockTimer = Timer(const Duration(milliseconds: 220), () => Native.sys('lock'));
                },
                onVerticalDragStart: editing ? null : (_) => _dragDir = sheet.value > 0 ? -1 : (cc.value > 0 ? 1 : 0),
                onVerticalDragUpdate: editing
                    ? null
                    : (d) {
                        if (_dragDir == 0 && d.delta.dy != 0) _dragDir = d.delta.dy < 0 ? -1 : 1;
                        _dragDir < 0 ? _drag(d.delta.dy) : _ccDrag(d.delta.dy);
                      },
                onVerticalDragEnd: editing
                    ? null
                    : (d) {
                        final v = d.primaryVelocity ?? 0;
                        _dragDir < 0 ? _settle(v) : _ccSettle(v);
                        _dragDir = 0;
                      },
                onLongPress: _enterEdit,
                child: Stack(
                  children: [
                    Positioned.fill(
                      child: ValueListenableBuilder(
                        valueListenable: page,
                        // workspace slide: the wall drifts a little, like hyprland's slide
                        builder: (_, pg, child) => Transform.translate(
                          // total drift stays inside the 6% overscan, however many workspaces
                          offset: Offset(pages > 1 ? -(pg / (pages - 1) - 0.5) * size.width * 0.05 : 0, 0),
                          child: child,
                        ),
                        child: DepthScene(
                          cfg: cfg,
                          veil: anyPanel,
                          // editing: in front, where its frame can be seen and touched
                          middleInFront: editing || _clockBuried(cfg, size),
                          middle: ListenableBuilder(
                            listenable: canvas,
                            builder: (_, _) => Stack(
                              children: [
                                if (cfg.homeWidgets.contains('clock')) _placed(cfg, size, 'clock'),
                              ],
                            ),
                          ),
                        ),
                      ),
                    ),
                    // home widgets, first page only, in front of the wallpaper
                    Positioned.fill(
                      child: ListenableBuilder(
                        listenable: canvas,
                        builder: (_, _) => Stack(
                          children: [
                            for (final id in cfg.homeWidgets)
                              if (id != 'clock') _placed(cfg, size, id),
                          ],
                        ),
                      ),
                    ),
                    // workspaces
                    Positioned.fill(
                      top: safeTop(context) + 18,
                      bottom: 200,
                      child: AnimatedBuilder(
                        animation: anyPanel,
                        builder: (_, child) => Offstage(offstage: anyPanel.value > 0, child: child),
                        child: PageView.builder(
                          controller: pager,
                          itemCount: pages,
                          itemBuilder: (_, i) => i == 0 ? const SizedBox.expand() : _workspace(i, cfg.pal),
                        ),
                      ),
                    ),
                    // clock and widgets live on the first page only; elsewhere
                    // their frames would swallow touches meant for the grid
                    if (editing)
                      Positioned.fill(
                        child: ValueListenableBuilder(
                          valueListenable: page,
                          builder: (_, pg, _) => pg.round() != 0
                              ? const SizedBox.shrink()
                              : EditLayer(
                                  ctl: canvas,
                                  ids: cfg.homeWidgets,
                                  scaleOf: (id) => cfg.wScale(id, home: true),
                                  stretchOf: (id) => cfg.wStretch(id, home: true),
                                  onStretch: (id, st) => Store.set(Store.cfg.value.withStretch(id, st, home: true)),
                                  top: (safeTop(context) + 30) / size.height,
                                  bottom: 1 - 330 / size.height,
                                  onPlace: (id, at) => Store.set(Store.cfg.value.withPlace(id, at, home: true)),
                                  onScale: (id, s) => Store.set(Store.cfg.value.withStyle(id, 's', s, home: true)),
                                  onTap: _openWidget,
                                  onRemove: _removeWidget,
                                ),
                        ),
                      ),
                    Positioned(
                      top: 0,
                      left: 0,
                      right: 0,
                      child: SlideTransition(
                        position: Tween(begin: Offset.zero, end: const Offset(0, -1.2)).animate(anyPanel),
                        child: _topBar(),
                      ),
                    ),
                    Positioned(
                      left: 14,
                      right: 14,
                      bottom: MediaQuery.viewPaddingOf(context).bottom + 8, // clear of the gesture zone
                      child: SlideTransition(
                        position: Tween(begin: Offset.zero, end: const Offset(0, 1.3)).animate(anyPanel),
                        child: Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [_workspaceBar(pages, cfg.pal), const SizedBox(height: 8), _dock(cfg)],
                        ),
                      ),
                    ),
                    Positioned.fill(
                      child: AnimatedBuilder(
                        animation: sheet,
                        builder: (_, child) => IgnorePointer(
                          ignoring: sheet.value < 0.5,
                          // drawer is not built at all while closed: no grid, no icons decoded
                          child: sheet.value == 0 ? const SizedBox.shrink() : child!,
                        ),
                        child: SlideTransition(
                          position: Tween(begin: const Offset(0, 1), end: Offset.zero).animate(sheet),
                          child: _Absorb(
                            child: Launcher(
                              key: launcherKey,
                              apps: visible,
                              frequent: _frequent(),
                              onLaunch: (a) {
                                _launch(a);
                                closeSheet(instant: true);
                              },
                              onMenu: appMenu,
                              onDrag: _drag,
                              onDragEnd: _settle,
                            ),
                          ),
                        ),
                      ),
                    ),
                    // control center, built only while pulled
                    Positioned.fill(
                      child: AnimatedBuilder(
                        animation: cc,
                        builder: (_, child) => IgnorePointer(
                          ignoring: cc.value < 0.5,
                          child: cc.value == 0 ? const SizedBox.shrink() : child!,
                        ),
                        child: SlideTransition(
                          position: Tween(begin: const Offset(0, -1), end: Offset.zero).animate(cc),
                          child: _Absorb(
                            child: ControlCenter(
                              key: ccKey,
                              onDrag: (dy) => _ccDrag(dy),
                              onDragEnd: _ccPushed,
                              onClose: closeCc,
                            ),
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  final canvas = CanvasCtl();
  Size? _clockBox; // the clock as last drawn

  /// The subject would hide the home clock: draw it in front instead.
  bool _clockBuried(Cfg cfg, Size size) {
    if (!cfg.homeWidgets.contains('clock') || cfg.clockAlwaysBehind(home: true)) return false;
    final at = cfg.placeOf('clock', home: true)!;
    final sc = cfg.clockSize(home: true);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      final box = context.findRenderObject() as RenderBox?;
      final r = box == null ? null : canvas.rectOf('clock', box);
      final b = _clockBox;
      if (r != null && (b == null || (b.width - r.width).abs() > 1 || (b.height - r.height).abs() > 1)) {
        setState(() => _clockBox = r.size);
      }
    });
    return cfg.clockBuried(
      at.dy,
      (_clockBox?.height ?? clockHeight(cfg.clockStyle, sc, date: cfg.dateFmt)) / size.height,
      x: at.dx,
      w: _clockBox == null ? (0.75 * sc).clamp(0.3, 0.95) : _clockBox!.width / size.width,
      screen: size,
      dateBelow: cfg.dateUnder(cfg.clockStyle),
    );
  }

  /// A home widget at its spot: centred on x, fading out as the pages slide.
  Widget _placed(Cfg cfg, Size size, String id) {
    final at = canvas.live[id] ?? cfg.placeOf(id, home: true) ?? const Offset(0.5, 0.3);
    final clockLum = id != 'clock'
        ? null
        : cfg.clockLum(
            cfg.clockStyle,
            at.dy,
            (_clockBox?.height ?? 120) / size.height,
            x: at.dx,
            w: (_clockBox?.width ?? size.width * 0.7) / size.width,
            screen: size,
          );
    return PlacedAt(
      at: at,
      child: FadeTransition(
            opacity: ReverseAnimation(AnimationMax<double>(sheet, cc)), // hidden under the drawer and panel
            child: ValueListenableBuilder(
              valueListenable: page,
              builder: (_, pg, child) => Opacity(opacity: (1 - pg).clamp(0.0, 1.0), child: child),
              child: RepaintBoundary(
                child: EditFrame(
                  ctl: canvas,
                  id: id,
                  editing: editing,
                  child: WidgetFace(
                    id: id,
                    cfg: cfg,
                    home: true,
                    scale: canvas.liveScale[id],
                    stretch: canvas.liveStretch[id],
                    lum: id == 'clock' ? clockLum?.face : cfg.wallLumAt(at.dy, 0.06, x: at.dx, w: 0.45, screen: size),
                    dateLum: clockLum?.date,
                  ),
                ),
              ),
            ),
          ),
    );
  }

  void _openWidget(String id) {
    if (id == 'clock') {
      clockSheet(context, lock: false);
      return;
    }
    widgetSheet(context, id, home: true, onRemove: () => _removeWidget(id));
  }

  void _removeWidget(String id) {
    HapticFeedback.lightImpact();
    final c = Store.cfg.value;
    Store.set(c.copy(homeWidgets: [...c.homeWidgets]..remove(id)).unplaced(id, home: true));
  }

  Future<void> _addWidget() async {
    if (pager.hasClients && (pager.page ?? 0) > 0.5) {
      await pager.animateToPage(0, duration: const Duration(milliseconds: 280), curve: Curves.easeOutCubic);
    }
    if (!mounted) return;
    final id = await widgetGallery(context, home: true);
    if (id == null || !mounted) return;
    // under the lowest widget, centred; above the dock
    final box = context.findRenderObject() as RenderBox?;
    final h = MediaQuery.sizeOf(context).height;
    final c = Store.cfg.value;
    var y = 0.25;
    if (box != null) {
      for (final o in c.homeWidgets) {
        final r = canvas.rectOf(o, box);
        if (r != null && r.bottom / h + 0.025 > y) y = r.bottom / h + 0.025;
      }
    }
    if (y > 0.6) y = 0.4;
    HapticFeedback.selectionClick();
    await Store.set(c.copy(homeWidgets: [...c.homeWidgets, id]).withPlace(id, Offset(0.5, y), home: true));
    canvas.sel = id;
  }

  Widget _workspace(int i, Pal p) {
    final list = [for (final id in ws[i - 1]) ?byPkg[id]];
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              R.look.kanji ? Text(_kanjiNum[i], style: R.jp(26, color: p.primary)) : const SizedBox.shrink(),
              SizedBox(width: R.look.kanji ? 10 : 0),
              Text(R.look.mono ? 'WORKSPACE ${i + 1}' : 'Page ${i + 1}', style: R.look.mono ? R.eyebrow(p.muted, 1.1) : R.sans(15, p.muted, w: FontWeight.w600)),
              const Spacer(),
              if (list.isEmpty && i == ws.length && ws.length > 1)
                GestureDetector(
                  onTap: () => removeWorkspace(i),
                  child: Text('[remove]', style: R.mono(11, color: p.muted)),
                ),
            ],
          ),
          const SizedBox(height: 14),
          if (list.isEmpty && editing)
            Expanded(
              child: Center(child: AddSlot(size: 64, onTap: () => _addTo(i))),
            )
          else if (list.isEmpty)
            Expanded(
              child: Center(
                child: Panel(
                  alpha: 0.5,
                  padding: const EdgeInsets.all(16),
                  child: Text(
                    'empty workspace\nlong-press any app → send to ${_kanjiNum[i]}',
                    textAlign: TextAlign.center,
                    style: R.mono(11, color: p.muted).copyWith(height: 1.6),
                  ),
                ),
              ),
            )
          else
            Panel(
              alpha: 0.45,
              padding: const EdgeInsets.all(6),
              child: GridView.count(
                shrinkWrap: true,
                crossAxisCount: 4,
                childAspectRatio: 0.82,
                physics: const NeverScrollableScrollPhysics(),
                children: [
                  for (final (k, a) in list.indexed)
                    editing
                        ? Center(child: _editable(a, i, k, _gridIcon(a, p)))
                        : GestureDetector(
                            onTap: () => _launch(a),
                            onLongPress: () => appMenu(a, onWorkspace: i),
                            behavior: HitTestBehavior.opaque,
                            child: _gridIcon(a, p),
                          ),
                  if (editing && list.length < 16) Center(child: AddSlot(size: 48, onTap: () => _addTo(i))),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Widget _gridIcon(App a, Pal p) => Column(
    mainAxisAlignment: MainAxisAlignment.center,
    mainAxisSize: MainAxisSize.min,
    children: [
      AppIcon(app: a, size: 48),
      const SizedBox(height: 6),
      Text(
        a.label,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: R.mono(10.5, color: p.fg),
      ),
    ],
  );

  /// Most-launched visible apps; falls back to recents until counts exist.
  List<App> _frequent() {
    final ids = freq.keys.where((k) => byPkg.containsKey(k) && !hidden.contains(k)).toList()
      ..sort((a, b) => freq[b]!.compareTo(freq[a]!));
    for (final r in recent) {
      if (!ids.contains(r) && !hidden.contains(r)) ids.add(r);
    }
    return [for (final id in ids.take(5)) ?byPkg[id]];
  }

  /// Status bar where the system one used to be. Time on the left, one
  /// capsule for network + battery on the right, and the middle kept free:
  /// the camera hole and XOS's island pills live there.
  Widget _topBar() {
    final cfg = Store.cfg.value;
    // dark ink over a bright sky, like a light status bar
    final p = cfg.pal.inkFor(cfg.wallLumAt(0, 0.035, w: 1, screen: MediaQuery.sizeOf(context)));
    final hole = topCutout(context);
    final w = MediaQuery.sizeOf(context).width;
    final barH = (hole?.bottom ?? 24) + 14;
    final gap = hole == null ? 0.0 : hole.width + 70; // room for the island pill to grow
    final side = (w - gap) / 2 - 18;
    TextStyle t(double s, {Color? c, FontWeight wt = FontWeight.w700}) => R
        .mono(s, color: c ?? p.fg, w: wt, track: 0.5)
        .copyWith(shadows: [Shadow(color: p.bg.withValues(alpha: 0.8), blurRadius: 8)]);
    return Container(
      height: barH,
      padding: const EdgeInsets.symmetric(horizontal: 18),
      decoration: BoxDecoration(
        color: cfg.barSolid ? p.bg.withValues(alpha: 0.85) : null,
        gradient: cfg.barSolid
            ? null
            : LinearGradient(
                begin: Alignment.topCenter,
                end: Alignment.bottomCenter,
                colors: [p.bg.withValues(alpha: 0.55), p.bg.withValues(alpha: 0)],
              ),
      ),
      alignment: Alignment.center,
      child: Row(
        children: [
          SizedBox(
            width: side,
            child: ValueListenableBuilder(
              valueListenable: Clock.now,
              builder: (_, n, _) => Row(
                children: [
                  Text(hhmm(n), style: t(14)),
                  if (cfg.barDay) ...[
                    const SizedBox(width: 8),
                    Container(width: 3, height: 3, color: p.primary),
                    const SizedBox(width: 8),
                  ],
                  if (cfg.barDay)
                    Flexible(
                      child: Text(
                        '${weekdayEn[n.weekday - 1]} ${n.day}',
                        overflow: TextOverflow.clip,
                        softWrap: false,
                        style: t(11, c: p.fg.withValues(alpha: 0.7), wt: FontWeight.w400),
                      ),
                    ),
                ],
              ),
            ),
          ),
          const Spacer(),
          SizedBox(
            width: side,
            child: Align(
              alignment: Alignment.centerRight,
              // two SIMs + wifi + battery can outgrow the side: shrink, never clip
              child: FittedBox(
                fit: BoxFit.scaleDown,
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                  decoration: BoxDecoration(
                    color: p.bg.withValues(alpha: 0.45),
                    borderRadius: BorderRadius.circular(99),
                    border: Border.all(color: p.fg.withValues(alpha: 0.10)),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      if (cfg.barNet)
                        ValueListenableBuilder(
                          valueListenable: cell,
                          builder: (_, c, _) => ValueListenableBuilder(
                            valueListenable: net,
                            builder: (_, n, _) => CellMeter(sims: c.$1, ims: c.$2, wifi: n.$1 == 'wifi', air: n.$1 == 'air'),
                          ),
                        ),
                      if (cfg.barNet)
                        Container(
                          width: 1,
                          height: 10,
                          margin: const EdgeInsets.symmetric(horizontal: 8),
                          color: p.fg.withValues(alpha: 0.2),
                        ),
                      ValueListenableBuilder(
                        valueListenable: battery,
                        builder: (_, b, _) => Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            _BatteryGlyph(level: b.$1, charging: b.$2, pal: p),
                            if (cfg.barPct) ...[const SizedBox(width: 5), Text('${b.$1}', style: t(11))],
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }

  /// hyprland-style workspace switcher, sits above the dock in thumb reach
  Widget _workspaceBar(int pages, Pal p) {
    return Row(
      mainAxisAlignment: MainAxisAlignment.center,
      children: [
        ValueListenableBuilder(
          valueListenable: page,
          // a soft pill under the numbers, so they read over any wallpaper
          builder: (_, pg, _) => Container(
            padding: const EdgeInsets.fromLTRB(4, 3, 0, 3),
            decoration: BoxDecoration(color: p.bg.withValues(alpha: 0.38), borderRadius: BorderRadius.circular(8)),
            child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              for (var i = 0; i < pages; i++)
                DragTarget<String>(
                  // drop an icon on a page number to move it there
                  onWillAcceptWithDetails: (_) => i > 0,
                  onAcceptWithDetails: (d) {
                    _place(d.data, list: i);
                    pager.animateToPage(i, duration: const Duration(milliseconds: 300), curve: Curves.easeOutCubic);
                  },
                  builder: (_, cand, _) => GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTap: () =>
                        pager.animateToPage(i, duration: const Duration(milliseconds: 300), curve: Curves.easeOutCubic),
                    child: AnimatedScale(
                      scale: cand.isEmpty ? 1 : 1.5,
                      duration: const Duration(milliseconds: 120),
                      // Ryoku numbers its pages; the other looks use dots, the
                      // current one drawn long, in a finger-sized target
                      child: !R.look.mono
                          ? SizedBox(
                              width: 22,
                              height: 18,
                              child: Center(
                                child: AnimatedContainer(
                                  duration: const Duration(milliseconds: 180),
                                  width: pg.round() == i ? 16 : 6,
                                  height: 6,
                                  decoration: BoxDecoration(
                                    color: pg.round() == i ? p.fg : p.fg.withValues(alpha: 0.4),
                                    borderRadius: BorderRadius.circular(3),
                                  ),
                                ),
                              ),
                            )
                          : Container(
                              width: 20,
                              height: 18,
                              margin: const EdgeInsets.symmetric(horizontal: 2),
                              alignment: Alignment.center,
                              decoration: BoxDecoration(
                                color: p.primary.withValues(alpha: pg.round() == i ? R.selectedFill : 0),
                                border: Border.all(color: pg.round() == i ? p.primary : p.muted.withValues(alpha: 0.3)),
                                borderRadius: BorderRadius.circular(3),
                              ),
                              child: Text(
                                '${i + 1}',
                                style: R.mono(10, color: pg.round() == i ? p.fg : p.muted, w: FontWeight.w700),
                              ),
                            ),
                    ),
                  ),
                ),
              if (ws.length < 5)
                GestureDetector(
                  onTap: addWorkspace,
                  behavior: HitTestBehavior.opaque,
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(6, 4, 10, 4),
                    child: Text('+', style: R.mono(13, color: p.muted.withValues(alpha: 0.8))),
                  ),
                ),
              if (ws.length >= 5) const SizedBox(width: 4),
            ],
          ),
          ),
        ),
      ],
    );
  }

  Widget _dock(Cfg cfg) {
    final p = cfg.pal;
    final pins = [for (final id in pinned) ?byPkg[id]];
    return Panel(
      alpha: 0.55,
      padding: const EdgeInsets.fromLTRB(12, 12, 12, 8),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceEvenly,
            children: [
              for (final (k, a) in pins.indexed) _dockIcon(a, k, cfg),
              if (editing && pins.length < 5) AddSlot(size: 48, onTap: () => _addTo(0)),
              if (pins.isEmpty && !editing) Text(R.look.mono ? 'long-press an app → pin to dock' : 'Long-press an app to pin it here', style: R.mono(10, color: p.muted)),
            ],
          ),
          if (editing)
            Padding(
              padding: const EdgeInsets.only(top: 10),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceEvenly,
                children: [
                  Expanded(child: EditTool(glyph: '件', label: 'widgets', onTap: _addWidget)),
                  Expanded(child: EditTool(glyph: '壁', label: 'wallpaper', onTap: () => _push(const WallsPage()))),
                  Expanded(child: EditTool(glyph: '切', label: 'crop', onTap: () => _push(const CropPage()))),
                  Expanded(child: EditTool(glyph: '錠', label: 'lock', onTap: () => _push(const LockScreen(editing: true)))),
                  Expanded(child: EditTool(glyph: '設', label: 'settings', onTap: _openSettings)),
                  Expanded(child: EditTool(glyph: '完', label: 'done', strong: true, onTap: _exitEdit)),
                ],
              ),
            )
          else
            // whole strip is a big tap target for the drawer
            GestureDetector(
              onTap: openSheet,
              behavior: HitTestBehavior.opaque,
              child: Padding(
                padding: const EdgeInsets.only(top: 10, bottom: 4),
                // Ryoku spells it out; the other looks show a grab handle, as
                // every phone does, instead of an instruction that never leaves
                child: R.look.kanji
                    ? Row(
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: [
                          Text('起動', style: R.jp(11, color: p.primary)),
                          const SizedBox(width: 8),
                          Text('APPS · SWIPE UP', style: R.eyebrow(p.muted, 0.9)),
                        ],
                      )
                    : Center(
                        child: Container(
                          width: 36,
                          height: 4,
                          margin: const EdgeInsets.symmetric(vertical: 3),
                          decoration: BoxDecoration(
                            color: p.fg.withValues(alpha: 0.35),
                            borderRadius: BorderRadius.circular(2),
                          ),
                        ),
                      ),
              ),
            ),
        ],
      ),
    );
  }

  Widget _dockIcon(App a, int k, Cfg cfg) {
    final p = cfg.pal;
    final visual = Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        AppIcon(app: a, size: 48),
        if (cfg.dockLabels) ...[
          const SizedBox(height: 4),
          SizedBox(
            width: 58,
            child: Text(
              a.label.toLowerCase(),
              textAlign: TextAlign.center,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: R.mono(9, color: p.muted),
            ),
          ),
        ],
      ],
    );
    if (editing) return _editable(a, 0, k, visual);
    return GestureDetector(onTap: () => _launch(a), onLongPress: () => appMenu(a), child: visual);
  }
}
