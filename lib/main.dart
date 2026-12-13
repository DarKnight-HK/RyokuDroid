import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'launcher.dart';
import 'lock.dart';
import 'native.dart';
import 'settings.dart';
import 'settings_page.dart';
import 'theme.dart';
import 'widgets.dart';

/// Full bleed: no system status/nav bars on home and lock (ryoku draws its own).
/// Gestures still work; a swipe from an edge reveals the bars transiently.
void immersive() => SystemChrome.setEnabledSystemUIMode(SystemUiMode.immersiveSticky);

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
void lockMain() async {
  await _boot();
  runApp(const Shell(child: LockScreen()));
}

/// MaterialApp + live palette from the store.
class Shell extends StatelessWidget {
  const Shell({super.key, required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder(
      valueListenable: Store.cfg,
      builder: (_, c, _) => PalScope(
        pal: c.pal,
        child: MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: ThemeData(
            brightness: Brightness.dark,
            scaffoldBackgroundColor: c.pal.bg,
            fontFamily: 'Mono',
            colorScheme: ColorScheme.dark(primary: c.pal.primary, surface: c.pal.bg, onSurface: c.pal.fg),
            textSelectionTheme: TextSelectionThemeData(
              cursorColor: c.pal.primary,
              selectionColor: c.pal.primary.withValues(alpha: 0.35),
            ),
            splashFactory: NoSplash.splashFactory,
          ),
          home: child,
        ),
      ),
    );
  }
}

const _kanjiNum = ['一', '二', '三', '四', '五', '六'];

class Home extends StatefulWidget {
  const Home({super.key});
  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> with SingleTickerProviderStateMixin, WidgetsBindingObserver {
  final battery = ValueNotifier<(int, bool)>((0, false));
  final net = ValueNotifier<(String, int)>(('none', 0));
  final page = ValueNotifier<double>(0); // fractional workspace position
  final pager = PageController();
  List<App> apps = [];
  Map<String, App> byPkg = {};
  List<String> pinned = [];
  List<String> hidden = [];
  List<String> recent = [];
  List<List<String>> ws = [[]]; // workspaces after the main one

  // drawer: 0 closed → 1 open, driven directly by the finger
  late final AnimationController sheet = AnimationController(vsync: this, duration: const Duration(milliseconds: 260));
  final launcherKey = GlobalKey<LauncherState>();

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    Native.on('home', _homePressed);
    pager.addListener(_onPage);
    Parallax.start();
    _refresh();
    Clock.now.addListener(_battery); // battery rides the minute tick, no extra timer
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    Clock.now.removeListener(_battery);
    pager.removeListener(_onPage);
    pager.dispose();
    sheet.dispose();
    battery.dispose();
    net.dispose();
    page.dispose();
    super.dispose();
  }

  void _onPage() => page.value = pager.hasClients ? (pager.page ?? 0) : 0;

  /// Home key: close drawer, else go back to the main workspace.
  void _homePressed() {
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
      default:
    }
  }

  Future<void> _battery() async {
    final b = await Native.battery();
    final n = await Native.net();
    if (!mounted) return;
    battery.value = b;
    net.value = n;
  }

  int _appsVersion = -1;

  Future<void> _refresh() async {
    _battery();
    // icons cross the channel only when a package changed; otherwise the
    // already-decoded images stay in place
    final v = await Native.appsVersion();
    final list = v == _appsVersion ? apps : await Native.apps();
    _appsVersion = v;
    var pins = await Store.pins();
    final hid = await Store.hidden();
    final rec = await Store.recents();
    final w = await Store.workspaces();
    if (pins.isEmpty) pins = _defaultPins(list);
    if (!mounted) return;
    final map = {for (final a in list) a.pkg: a};
    setState(() {
      apps = list;
      byPkg = map;
      hidden = hid;
      recent = rec.where(map.containsKey).toList();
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
    sheet.animateTo(1, curve: Curves.easeOutCubic);
  }

  void closeSheet({bool instant = false}) {
    launcherKey.currentState?.reset();
    FocusManager.instance.primaryFocus?.unfocus();
    instant ? sheet.value = 0 : sheet.animateTo(0, curve: Curves.easeOutCubic);
  }

  /// finger drag in pixels (positive = down) → sheet position
  void _drag(double dy) {
    final h = MediaQuery.sizeOf(context).height;
    sheet.value = (sheet.value - dy / (h * 0.6)).clamp(0.0, 1.0);
  }

  void _settle(double velocity) {
    if (velocity < -300 || (velocity.abs() <= 300 && sheet.value > 0.5)) {
      if (sheet.value < 1) HapticFeedback.lightImpact();
      sheet.animateTo(1, curve: Curves.easeOutCubic);
    } else {
      closeSheet();
    }
  }

  void _launch(App a) {
    HapticFeedback.selectionClick();
    Native.launch(a.pkg);
    recent
      ..remove(a.pkg)
      ..insert(0, a.pkg);
    if (recent.length > 8) recent.removeLast();
    Store.setRecents(recent);
  }

  void _openSettings() {
    HapticFeedback.heavyImpact();
    Navigator.of(context)
        .push(
          PageRouteBuilder(
            transitionDuration: const Duration(milliseconds: 220),
            pageBuilder: (_, a, _) => FadeTransition(opacity: a, child: const SettingsPage()),
          ),
        )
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
                  child: Text(glyph, style: R.jp(16, color: p.primary)),
                ),
                Text(label, style: R.mono(14, color: p.fg)),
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
                    Tinted(icon: a.icon, size: 34),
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
                            child: Text(i <= ws.length ? '${i + 1}' : '+', style: R.mono(15, color: p.fg, w: FontWeight.w700)),
                          ),
                        ),
                      ),
                  ],
                ),
                const SizedBox(height: 4),
                if (onWorkspace != null) item('外', 'remove from workspace', () => removeFromWorkspace(a)),
                item('隠', 'hide from drawer', () => toggleHidden(a)),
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
    final eased = CurvedAnimation(parent: sheet, curve: Curves.linear);
    final hud = ReverseAnimation(sheet);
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
          builder: (context, cfg, _) => GestureDetector(
            behavior: HitTestBehavior.opaque,
            onVerticalDragUpdate: (d) {
              if (sheet.value > 0 || d.delta.dy < 0) _drag(d.delta.dy);
            },
            onVerticalDragEnd: (d) {
              final v = d.primaryVelocity ?? 0;
              if (sheet.value > 0) return _settle(v);
              if (v > 250) Native.shade();
            },
            onDoubleTap: Native.shade,
            onLongPress: _openSettings,
            child: Stack(
              children: [
                Positioned.fill(
                  child: ValueListenableBuilder(
                    valueListenable: page,
                    // workspace slide: the wall drifts a little, like hyprland's slide
                    builder: (_, pg, child) => Transform.translate(offset: Offset(-pg * 18, 0), child: child),
                    child: DepthScene(
                      cfg: cfg,
                      veil: sheet,
                      middleInFront: cfg.clockBuried(cfg.clockY, clockHeight(cfg.clockStyle, cfg.clockScale) / size.height),
                      middle: Stack(
                        children: [
                          Positioned(
                            top: size.height * cfg.clockY,
                            left: 0,
                            right: 0,
                            child: FadeTransition(
                              opacity: hud,
                              child: ValueListenableBuilder(
                                valueListenable: page,
                                builder: (_, pg, child) => Opacity(opacity: (1 - pg).clamp(0.0, 1.0), child: child),
                                child: RepaintBoundary(
                                  child: BigClock(style: cfg.clockStyle, scale: cfg.clockScale),
                                ),
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
                // workspaces
                Positioned.fill(
                  top: safeTop(context) + 60,
                  bottom: 200,
                  child: FadeTransition(
                    opacity: hud,
                    child: PageView.builder(
                      controller: pager,
                      itemCount: pages,
                      itemBuilder: (_, i) => i == 0 ? const SizedBox.expand() : _workspace(i, cfg.pal),
                    ),
                  ),
                ),
                Positioned(
                  top: safeTop(context),
                  left: 14,
                  right: 14,
                  child: FadeTransition(opacity: hud, child: _topBar()),
                ),
                Positioned(
                  left: 14,
                  right: 14,
                  bottom: 18,
                  child: FadeTransition(
                    opacity: hud,
                    child: SlideTransition(
                      position: Tween(begin: Offset.zero, end: const Offset(0, 0.4)).animate(eased),
                      child: Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [_workspaceBar(pages, cfg.pal), const SizedBox(height: 8), _dock(cfg)],
                      ),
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
                    child: FadeTransition(
                      opacity: sheet,
                      child: SlideTransition(
                        position: Tween(begin: const Offset(0, 0.25), end: Offset.zero).animate(sheet),
                        child: Launcher(
                          key: launcherKey,
                          apps: visible,
                          recents: [
                            for (final r in recent)
                              if (!hidden.contains(r)) byPkg[r]!,
                          ],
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
              ],
            ),
          ),
        ),
      ),
    );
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
              Text(_kanjiNum[i], style: R.jp(26, color: p.primary)),
              const SizedBox(width: 10),
              Text('WORKSPACE ${i + 1}', style: R.eyebrow(p.muted, 1.1)),
              const Spacer(),
              if (list.isEmpty && i == ws.length && ws.length > 1)
                GestureDetector(
                  onTap: () => removeWorkspace(i),
                  child: Text('[remove]', style: R.mono(11, color: p.muted)),
                ),
            ],
          ),
          const SizedBox(height: 14),
          if (list.isEmpty)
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
                  for (final a in list)
                    GestureDetector(
                      onTap: () => _launch(a),
                      onLongPress: () => appMenu(a, onWorkspace: i),
                      behavior: HitTestBehavior.opaque,
                      child: Column(
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: [
                          Tinted(icon: a.icon, size: 48),
                          const SizedBox(height: 6),
                          Text(
                            a.label,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: R.mono(10.5, color: p.fg),
                          ),
                        ],
                      ),
                    ),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Widget _topBar() {
    final p = Store.cfg.value.pal;
    return Panel(
      alpha: 0.5,
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
      child: Row(children: [
        ValueListenableBuilder(valueListenable: Clock.now, builder: (_, n, _) => Eyebrow(dateLine(n))),
        const Spacer(),
        // small time only when the big clock is off screen
        ValueListenableBuilder(
          valueListenable: page,
          builder: (_, pg, _) => pg < 0.5
              ? const SizedBox.shrink()
              : ValueListenableBuilder(
                  valueListenable: Clock.now,
                  builder: (_, n, _) => Padding(
                    padding: const EdgeInsets.only(right: 10),
                    child: Text(
                      '${n.hour.toString().padLeft(2, '0')}:${n.minute.toString().padLeft(2, '0')}',
                      style: R.mono(11, color: p.fg, w: FontWeight.w700, track: 1),
                    ),
                  ),
                ),
        ),
        ValueListenableBuilder(valueListenable: net, builder: (_, n, _) => NetMeter(kind: n.$1, level: n.$2)),
        const SizedBox(width: 10),
        ValueListenableBuilder(
          valueListenable: battery,
          builder: (_, b, _) => BatteryMeter(level: b.$1, charging: b.$2),
        ),
      ]),
    );
  }

  /// hyprland-style workspace switcher, sits above the dock in thumb reach
  Widget _workspaceBar(int pages, Pal p) {
    return Row(
      mainAxisAlignment: MainAxisAlignment.center,
      children: [
        ValueListenableBuilder(
          valueListenable: page,
          builder: (_, pg, _) => Row(
            children: [
              for (var i = 0; i < pages; i++)
                GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () =>
                      pager.animateToPage(i, duration: const Duration(milliseconds: 300), curve: Curves.easeOutCubic),
                  child: Container(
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
              if (ws.length < 5)
                GestureDetector(
                  onTap: addWorkspace,
                  behavior: HitTestBehavior.opaque,
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(6, 4, 10, 4),
                    child: Text('+', style: R.mono(13, color: p.muted.withValues(alpha: 0.6))),
                  ),
                ),
            ],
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
              for (final a in pins)
                GestureDetector(
                  onTap: () => _launch(a),
                  onLongPress: () => appMenu(a),
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Tinted(icon: a.icon, size: 48),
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
                  ),
                ),
              if (pins.isEmpty) Text('long-press an app → pin to dock', style: R.mono(10, color: p.muted)),
            ],
          ),
          // whole strip is a big tap target for the drawer
          GestureDetector(
            onTap: openSheet,
            behavior: HitTestBehavior.opaque,
            child: Padding(
              padding: const EdgeInsets.only(top: 10, bottom: 4),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  Text('起動', style: R.jp(11, color: p.primary)),
                  const SizedBox(width: 8),
                  Text('APPS · SWIPE UP', style: R.eyebrow(p.muted, 0.9)),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }
}
