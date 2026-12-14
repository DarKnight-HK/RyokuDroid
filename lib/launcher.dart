import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'widgets.dart';

/// Drawer categories, from ApplicationInfo.category (no permission, no guessing).
class Cat {
  const Cat(this.name, this.jp, this.ids);
  final String name, jp;
  final Set<int> ids;
}

const cats = [
  Cat('all', '全', {}),
  Cat('social', '話', {4}),
  Cat('media', '映', {1, 2, 3}),
  Cat('games', '遊', {0}),
  Cat('tools', '具', {5, 6, 7, 8}),
  Cat('other', '他', {-1}),
];

/// Things search can run besides apps.
const _actions = <(String, String, String)>[
  ('wifi', 'internet', '󰖩'),
  ('bluetooth', 'bluetooth', '󰂯'),
  ('hotspot', 'hotspot', '󰀂'),
  ('location', 'location', '󰍎'),
  ('sound', 'volume', '󰕾'),
  ('display', 'display', '󰃟'),
  ('battery', 'battery', '󰁹'),
  ('settings', 'settings', '󰒓'),
];

/// The ryoku drawer:
///  - category pages you swipe sideways, like workspaces
///  - a frequent strip of the apps you actually open
///  - single-column rows: labels first, easy to scan
///  - letter strip along the bottom edge: slide the thumb, list follows live
///  - rofi search at the bottom that also runs system actions
class Launcher extends StatefulWidget {
  const Launcher({
    super.key,
    required this.apps,
    required this.frequent,
    required this.onLaunch,
    required this.onMenu,
    required this.onDrag,
    required this.onDragEnd,
  });
  final List<App> apps;
  final List<App> frequent;
  final void Function(App) onLaunch;
  final void Function(App) onMenu;
  final void Function(double dy) onDrag;
  final void Function(double velocity) onDragEnd;

  @override
  State<Launcher> createState() => LauncherState();
}

class LauncherState extends State<Launcher> {
  static const rowH = 58.0;

  final ctrl = TextEditingController();
  final node = FocusNode();
  final pages = PageController();
  final chipScroll = ScrollController();
  final chipKeys = <int, GlobalKey>{};
  final scrolls = <int, ScrollController>{};
  int cat = 0;
  String q = '';
  String? scrub;
  bool _pulling = false;

  ScrollController _scroll(int i) => scrolls.putIfAbsent(i, ScrollController.new);

  void reset() {
    ctrl.clear();
    node.unfocus();
    if (q.isNotEmpty || cat != 0 || scrub != null) {
      setState(() {
        q = '';
        scrub = null;
        cat = 0;
      });
    }
    if (pages.hasClients) pages.jumpToPage(0);
    for (final c in scrolls.values) {
      if (c.hasClients) c.jumpTo(0);
    }
  }

  @override
  void dispose() {
    ctrl.dispose();
    node.dispose();
    pages.dispose();
    chipScroll.dispose();
    for (final c in scrolls.values) {
      c.dispose();
    }
    super.dispose();
  }

  static int score(String text, String q) {
    final t = text.toLowerCase();
    if (t.startsWith(q)) return 1000 - t.length;
    final idx = t.indexOf(q);
    if (idx >= 0) return 700 - idx + (idx > 0 && t[idx - 1] == ' ' ? 50 : 0);
    var ti = 0, s = 0;
    for (final c in q.split('')) {
      final f = t.indexOf(c, ti);
      if (f < 0) return 0;
      s += 10 - (f - ti).clamp(0, 9);
      ti = f + 1;
    }
    return s;
  }

  List<App> _inCat(int i) => i == 0
      ? widget.apps
      : [
          for (final a in widget.apps)
            if (cats[i].ids.contains(a.cat)) a,
        ];

  // tabs off: one page, every app
  List<int> get _visibleCats => [
    for (var i = 0; i < (Store.cfg.value.drawerTabs ? cats.length : 1); i++)
      if (i == 0 || _inCat(i).isNotEmpty) i,
  ];

  /// One grid row's height, from the icon size and whether names show.
  static double gridH(Cfg c) => 52 * c.iconScale + (c.drawerLabels ? 34 : 18);

  String _letter(App a) {
    final c = a.label.isEmpty ? '#' : a.label[0].toUpperCase();
    return RegExp(r'[A-Z]').hasMatch(c) ? c : '#';
  }

  void _scrubTo(double x, double width, List<String> letters, List<App> list, int page) {
    final i = (x / width * letters.length).floor().clamp(0, letters.length - 1);
    final l = letters[i];
    if (l == scrub) return;
    HapticFeedback.selectionClick();
    setState(() => scrub = l);
    final idx = list.indexWhere((a) => _letter(a) == l);
    final sc = _scroll(page);
    final c = Store.cfg.value;
    final freqH = page == 0 && widget.frequent.isNotEmpty && c.drawerFrequent ? _freqH : 0.0;
    final y = c.drawerGrid ? (idx ~/ c.drawerColumns) * gridH(c) : idx * rowH;
    if (idx >= 0 && sc.hasClients) sc.jumpTo((freqH + y).clamp(0, sc.position.maxScrollExtent));
  }

  static const _freqH = 112.0;

  bool _onScroll(ScrollNotification n) {
    if (n.metrics.axis != Axis.vertical) return false;
    if (n is OverscrollNotification && n.overscroll < 0 && n.dragDetails != null) {
      _pulling = true;
      widget.onDrag(-n.overscroll);
    } else if (n is ScrollUpdateNotification && _pulling && n.dragDetails != null) {
      widget.onDrag(-(n.scrollDelta ?? 0));
    } else if (n is ScrollEndNotification && _pulling) {
      _pulling = false;
      widget.onDragEnd(n.dragDetails?.primaryVelocity ?? 0);
    }
    return false;
  }

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final pad = MediaQuery.paddingOf(context);
    final kb = MediaQuery.viewInsetsOf(context).bottom;
    final vis = _visibleCats;
    final searching = q.isNotEmpty;

    return Padding(
      padding: EdgeInsets.fromLTRB(12, safeTop(context) + 4, 12, (kb > 0 ? kb : pad.bottom) + 14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // header + category tabs; dragging here closes
          GestureDetector(
            behavior: HitTestBehavior.opaque,
            onVerticalDragUpdate: (d) => widget.onDrag(d.delta.dy),
            onVerticalDragEnd: (d) => widget.onDragEnd(d.primaryVelocity ?? 0),
            child: Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: Column(
                children: [
                  Container(width: 36, height: 3, color: p.muted.withValues(alpha: 0.5)),
                  const SizedBox(height: 12),
                  if (searching)
                    Row(children: [Eyebrow('search · $q')])
                  else if (Store.cfg.value.drawerTabs)
                    SizedBox(
                      height: 34,
                      child: ListView(
                        controller: chipScroll,
                        scrollDirection: Axis.horizontal,
                        children: [
                          for (final i in vis)
                            GestureDetector(
                              key: chipKeys.putIfAbsent(i, GlobalKey.new),
                              onTap: () => pages.animateToPage(
                                vis.indexOf(i),
                                duration: const Duration(milliseconds: 260),
                                curve: Curves.easeOutCubic,
                              ),
                              child: Container(
                                margin: const EdgeInsets.only(right: 6),
                                padding: const EdgeInsets.symmetric(horizontal: 12),
                                alignment: Alignment.center,
                                decoration: BoxDecoration(
                                  color: p.primary.withValues(alpha: cat == i ? R.selectedFill : 0.04),
                                  border: Border.all(color: cat == i ? p.primary : p.muted.withValues(alpha: 0.25)),
                                  borderRadius: BorderRadius.circular(R.radius - 2),
                                ),
                                child: Row(
                                  children: [
                                    Mark(cats[i].jp, size: 12, color: cat == i ? p.primary : p.muted),
                                    const SizedBox(width: 7),
                                    Text(R.label(cats[i].name), style: R.caption(cat == i ? p.fg : p.muted, 0.95)),
                                  ],
                                ),
                              ),
                            ),
                        ],
                      ),
                    ),
                ],
              ),
            ),
          ),
          Expanded(
            child: NotificationListener<ScrollNotification>(
              onNotification: _onScroll,
              child: searching
                  ? _results(p)
                  : PageView.builder(
                      controller: pages,
                      itemCount: vis.length,
                      onPageChanged: (i) {
                        HapticFeedback.selectionClick();
                        setState(() {
                          cat = vis[i];
                          scrub = null;
                        });
                        // keep the selected chip on screen
                        final ctx = chipKeys[vis[i]]?.currentContext;
                        if (ctx != null) {
                          Scrollable.ensureVisible(
                            ctx,
                            alignment: 0.5,
                            duration: const Duration(milliseconds: 220),
                            curve: Curves.easeOutCubic,
                          );
                        }
                      },
                      itemBuilder: (_, i) => _page(p, vis[i]),
                    ),
            ),
          ),
          if (!searching && Store.cfg.value.drawerLetters) _letterStrip(p),
          const SizedBox(height: 8),
          _search(p),
        ],
      ),
    );
  }

  Widget _page(Pal p, int i) {
    final list = _inCat(i);
    final c = Store.cfg.value;
    final showFreq = i == 0 && widget.frequent.isNotEmpty && c.drawerFrequent;
    final cols = c.drawerColumns.clamp(3, 6).toInt();
    // a grid is laid out as rows of [cols], every row the same height, so
    // the A–Z strip can jump straight to a letter
    final rows = c.drawerGrid ? (list.length + cols - 1) ~/ cols : list.length;
    return Stack(
      children: [
        ListView.builder(
          controller: _scroll(i),
          physics: const ClampingScrollPhysics(),
          padding: EdgeInsets.zero,
          itemCount: rows + (showFreq ? 1 : 0),
          itemBuilder: (_, k) {
            if (showFreq && k == 0) return _frequent(p);
            final r = k - (showFreq ? 1 : 0);
            if (!c.drawerGrid) {
              final a = list[r];
              return _Row(app: a, onTap: () => widget.onLaunch(a), onLong: () => widget.onMenu(a));
            }
            return SizedBox(
              height: gridH(c),
              child: Row(
                children: [
                  for (var j = r * cols; j < r * cols + cols; j++)
                    Expanded(
                      child: j >= list.length
                          ? const SizedBox()
                          : GestureDetector(
                              behavior: HitTestBehavior.opaque,
                              onTap: () => widget.onLaunch(list[j]),
                              onLongPress: () => widget.onMenu(list[j]),
                              child: Column(
                                mainAxisAlignment: MainAxisAlignment.center,
                                children: [
                                  AppIcon(app: list[j], size: 52),
                                  if (c.drawerLabels) ...[
                                    const SizedBox(height: 6),
                                    Padding(
                                      padding: const EdgeInsets.symmetric(horizontal: 2),
                                      child: Text(
                                        list[j].label,
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        textAlign: TextAlign.center,
                                        style: R.mono(11, color: p.fg.withValues(alpha: 0.9)),
                                      ),
                                    ),
                                  ],
                                ],
                              ),
                            ),
                    ),
                ],
              ),
            );
          },
        ),
        // big letter while scrubbing
        if (scrub != null && cat == i)
          Center(
            child: Panel(
              alpha: 0.85,
              padding: const EdgeInsets.symmetric(horizontal: 26, vertical: 14),
              child: Text(
                scrub!,
                style: R.mono(44, color: p.primary, w: FontWeight.w700),
              ),
            ),
          ),
      ],
    );
  }

  Widget _frequent(Pal p) {
    return SizedBox(
      height: _freqH,
      child: Padding(
        padding: const EdgeInsets.only(bottom: 10),
        child: Panel(
          alpha: 0.45,
          padding: const EdgeInsets.fromLTRB(6, 10, 6, 6),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Padding(
                padding: const EdgeInsets.only(left: 8, bottom: 8),
                child: Text(R.k('FREQUENT · 常用', 'FREQUENT'), style: R.eyebrow(p.muted).copyWith(fontFamilyFallback: const ['Jp'])),
              ),
              Row(
                children: [
                  for (final a in widget.frequent.take(5))
                    Expanded(
                      child: GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTap: () => widget.onLaunch(a),
                        onLongPress: () => widget.onMenu(a),
                        child: Column(
                          children: [
                            AppIcon(app: a, size: 40),
                            const SizedBox(height: 4),
                            Text(
                              a.label,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: R.mono(10, color: p.fg.withValues(alpha: 0.85)),
                            ),
                          ],
                        ),
                      ),
                    ),
                  for (var i = widget.frequent.length; i < 5; i++) const Expanded(child: SizedBox()),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _results(Pal p) {
    final acts = [
      for (final a in _actions)
        if (a.$1.startsWith(q)) a,
    ];
    final scored = <(App, int)>[
      for (final a in widget.apps)
        if (score(a.label, q) case final s when s > 0) (a, s),
    ]..sort((a, b) => b.$2.compareTo(a.$2));
    final list = [for (final e in scored) e.$1];
    return ListView(
      padding: EdgeInsets.zero,
      physics: const ClampingScrollPhysics(),
      children: [
        for (var i = 0; i < list.length; i++)
          _Row(
            app: list[i],
            cursor: i == 0,
            onTap: () => widget.onLaunch(list[i]),
            onLong: () => widget.onMenu(list[i]),
          ),
        for (final a in acts)
          GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTap: () {
              Native.panel(a.$2);
              reset();
            },
            child: SizedBox(
              height: rowH,
              child: Row(
                children: [
                  SizedBox(
                    width: 48,
                    child: Center(
                      child: Text(a.$3, style: R.mono(20, color: p.primary)),
                    ),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Text(a.$1, style: R.mono(15, color: p.fg)),
                  ),
                  Text('ACTION', style: R.eyebrow(p.muted, 0.85)),
                  const SizedBox(width: 8),
                ],
              ),
            ),
          ),
        if (list.isEmpty && acts.isEmpty)
          Padding(
            padding: const EdgeInsets.only(top: 40),
            child: Center(
              child: Text('no match for "$q"', style: R.mono(12, color: p.muted)),
            ),
          ),
      ],
    );
  }

  /// A–Z along the bottom edge: the thumb slides sideways, the list follows.
  Widget _letterStrip(Pal p) {
    final list = _inCat(cat);
    final letters = <String>[];
    for (final a in list) {
      final l = _letter(a);
      if (letters.isEmpty || letters.last != l) letters.add(l);
    }
    if (letters.length < 2) return const SizedBox.shrink();
    final page = cat;
    return LayoutBuilder(
      builder: (_, box) => GestureDetector(
        behavior: HitTestBehavior.opaque,
        onHorizontalDragStart: (d) => _scrubTo(d.localPosition.dx, box.maxWidth, letters, list, page),
        onHorizontalDragUpdate: (d) => _scrubTo(d.localPosition.dx, box.maxWidth, letters, list, page),
        onTapDown: (d) => _scrubTo(d.localPosition.dx, box.maxWidth, letters, list, page),
        onHorizontalDragEnd: (_) => setState(() => scrub = null),
        onTapUp: (_) => Future.delayed(const Duration(milliseconds: 250), () {
          if (mounted) setState(() => scrub = null);
        }),
        child: Container(
          height: 38,
          margin: const EdgeInsets.only(top: 8),
          decoration: BoxDecoration(
            color: p.bg.withValues(alpha: 0.45),
            borderRadius: BorderRadius.circular(R.radius),
            border: Border.all(color: p.muted.withValues(alpha: 0.18)),
          ),
          child: Row(
            mainAxisAlignment: MainAxisAlignment.spaceEvenly,
            children: [
              for (final l in letters)
                Text(
                  l,
                  style: R.mono(l == scrub ? 14 : 10, color: l == scrub ? p.primary : p.muted, w: FontWeight.w700),
                ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _search(Pal p) {
    return Panel(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 2),
      child: Row(
        children: [
          Text(
            '›',
            style: R.mono(20, color: p.primary, w: FontWeight.w700),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: TextField(
              controller: ctrl,
              focusNode: node,
              autocorrect: false,
              enableSuggestions: false,
              style: R.mono(15, color: p.fg),
              cursorColor: p.primary,
              textInputAction: TextInputAction.go,
              decoration: InputDecoration(
                border: InputBorder.none,
                hintText: 'apps, wifi, settings…',
                hintStyle: R.mono(14, color: p.muted.withValues(alpha: 0.6)),
              ),
              onChanged: (v) => setState(() => q = v.trim().toLowerCase()),
              onSubmitted: (_) {
                App? best;
                var bestScore = 0;
                for (final a in widget.apps) {
                  final s = score(a.label, q);
                  if (s > bestScore) (best, bestScore) = (a, s);
                }
                if (best != null) {
                  widget.onLaunch(best);
                } else {
                  final act = _actions.where((a) => a.$1.startsWith(q)).firstOrNull;
                  if (act != null) Native.panel(act.$2);
                }
              },
            ),
          ),
          if (q.isNotEmpty)
            GestureDetector(
              onTap: () {
                ctrl.clear();
                setState(() => q = '');
              },
              child: Padding(
                padding: const EdgeInsets.all(6),
                child: Text('✕', style: R.mono(14, color: p.muted)),
              ),
            )
          else
            Mark('検索', size: 12, color: p.muted),
        ],
      ),
    );
  }
}

class _Row extends StatelessWidget {
  const _Row({required this.app, required this.onTap, required this.onLong, this.cursor = false});
  final App app;
  final bool cursor;
  final VoidCallback onTap, onLong;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final tag = cats.skip(1).where((c) => c.ids.contains(app.cat)).firstOrNull;
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      onLongPress: onLong,
      child: Container(
        height: LauncherState.rowH,
        padding: const EdgeInsets.symmetric(horizontal: 6),
        decoration: BoxDecoration(
          color: p.primary.withValues(alpha: cursor ? R.selectedFill : 0),
          borderRadius: BorderRadius.circular(R.radius - 2),
        ),
        child: Row(
          children: [
            Container(width: 2, height: 22, color: cursor ? p.primary : Colors.transparent),
            const SizedBox(width: 8),
            AppIcon(app: app, size: 34),
            const SizedBox(width: 14),
            Expanded(
              child: Text(
                app.label,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: R.mono(13.5, color: p.fg.withValues(alpha: 0.92)),
              ),
            ),
            if (tag != null && R.look.kanji) Text(tag.jp, style: R.jp(12, color: p.muted.withValues(alpha: 0.7))),
            const SizedBox(width: 6),
          ],
        ),
      ),
    );
  }
}
