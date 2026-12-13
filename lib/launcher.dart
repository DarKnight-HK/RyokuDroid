import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'theme.dart';
import 'widgets.dart';

/// App drawer built for a thumb:
///  - recents row at the top, grid of icon + label (big targets, labels visible)
///  - A–Z scrubber on the right edge: drag to jump, haptic per letter
///  - search field at the bottom, keyboard only when the user taps it
///  - pull down from the top of the grid to close (the sheet follows the finger)
class Launcher extends StatefulWidget {
  const Launcher({
    super.key,
    required this.apps,
    required this.recents,
    required this.onLaunch,
    required this.onMenu,
    required this.onDrag,
    required this.onDragEnd,
  });
  final List<App> apps;
  final List<App> recents;
  final void Function(App) onLaunch;
  final void Function(App) onMenu;
  final void Function(double dy) onDrag; // pixels, positive = downward
  final void Function(double velocity) onDragEnd;

  @override
  State<Launcher> createState() => LauncherState();
}

class LauncherState extends State<Launcher> {
  static const cols = 4;
  static const rowH = 92.0;

  final ctrl = TextEditingController();
  final node = FocusNode();
  final scroll = ScrollController();
  String q = '';
  String? scrubLetter;
  bool _pulling = false;

  void reset() {
    ctrl.clear();
    node.unfocus();
    if (q.isNotEmpty) setState(() => q = '');
    if (scroll.hasClients) scroll.jumpTo(0);
  }

  @override
  void dispose() {
    ctrl.dispose();
    node.dispose();
    scroll.dispose();
    super.dispose();
  }

  /// subsequence fuzzy score; prefix and word-start hits rank highest.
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

  List<App> get results {
    if (q.isEmpty) return widget.apps;
    final scored = <(App, int)>[
      for (final a in widget.apps)
        if (score(a.label, q) case final s when s > 0) (a, s),
    ];
    scored.sort((a, b) => b.$2.compareTo(a.$2));
    return [for (final e in scored) e.$1];
  }

  String _letter(App a) {
    final c = a.label.isEmpty ? '#' : a.label[0].toUpperCase();
    return RegExp(r'[A-Z]').hasMatch(c) ? c : '#';
  }

  void _scrubTo(double y, double height, List<String> letters, List<App> list) {
    final i = (y / height * letters.length).floor().clamp(0, letters.length - 1);
    final l = letters[i];
    if (l == scrubLetter) return;
    HapticFeedback.selectionClick();
    setState(() => scrubLetter = l);
    final idx = list.indexWhere((a) => _letter(a) == l);
    if (idx >= 0 && scroll.hasClients) {
      final off = (idx ~/ cols) * rowH + (widget.recents.isEmpty ? 0 : 0);
      scroll.jumpTo(off.clamp(0, scroll.position.maxScrollExtent));
    }
  }

  /// Pull-to-close: overscroll at the top drags the whole sheet down.
  bool _onScroll(ScrollNotification n) {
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
    final list = results;
    final letters = <String>[];
    if (q.isEmpty) {
      for (final a in list) {
        final l = _letter(a);
        if (letters.isEmpty || letters.last != l) letters.add(l);
      }
    }

    return Padding(
      padding: EdgeInsets.fromLTRB(10, safeTop(context) + 4, 4, (kb > 0 ? kb : pad.bottom) + 14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // grab handle + header: also draggable to close
          GestureDetector(
            behavior: HitTestBehavior.opaque,
            onVerticalDragUpdate: (d) => widget.onDrag(d.delta.dy),
            onVerticalDragEnd: (d) => widget.onDragEnd(d.primaryVelocity ?? 0),
            child: Padding(
              padding: const EdgeInsets.fromLTRB(4, 4, 10, 12),
              child: Column(
                children: [
                  Container(width: 36, height: 3, color: p.muted.withValues(alpha: 0.5)),
                  const SizedBox(height: 12),
                  Row(
                    children: [
                      Eyebrow('apps · ${list.length}'),
                      const Spacer(),
                      if (scrubLetter != null)
                        Text(
                          scrubLetter!,
                          style: R.mono(12, color: p.primary, w: FontWeight.w700),
                        ),
                    ],
                  ),
                ],
              ),
            ),
          ),
          if (q.isEmpty && widget.recents.isNotEmpty) ...[
            Padding(
              padding: const EdgeInsets.fromLTRB(4, 0, 10, 8),
              child: Panel(
                alpha: 0.4,
                padding: const EdgeInsets.fromLTRB(4, 10, 4, 6),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Padding(
                      padding: const EdgeInsets.only(left: 8, bottom: 6),
                      child: Text('RECENT · 最近', style: R.eyebrow(p.muted).copyWith(fontFamilyFallback: const ['Jp'])),
                    ),
                    Row(
                      children: [
                        for (final a in widget.recents.take(cols))
                          Expanded(
                            child: _Tile(app: a, onTap: () => widget.onLaunch(a), onLong: () => widget.onMenu(a)),
                          ),
                        for (var i = widget.recents.length; i < cols; i++) const Expanded(child: SizedBox()),
                      ],
                    ),
                  ],
                ),
              ),
            ),
          ],
          Expanded(
            child: Row(
              children: [
                Expanded(
                  child: NotificationListener<ScrollNotification>(
                    onNotification: _onScroll,
                    child: GridView.builder(
                      controller: scroll,
                      physics: const ClampingScrollPhysics(),
                      padding: const EdgeInsets.only(bottom: 8),
                      gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
                        crossAxisCount: cols,
                        mainAxisExtent: rowH,
                      ),
                      itemCount: list.length,
                      itemBuilder: (_, i) => _Tile(
                        app: list[i],
                        cursor: i == 0 && q.isNotEmpty,
                        onTap: () => widget.onLaunch(list[i]),
                        onLong: () => widget.onMenu(list[i]),
                      ),
                    ),
                  ),
                ),
                // A–Z scrubber: a 28px column the thumb can drag down
                if (letters.length > 1)
                  LayoutBuilder(
                    builder: (_, box) => GestureDetector(
                      behavior: HitTestBehavior.opaque,
                      onVerticalDragStart: (d) => _scrubTo(d.localPosition.dy, box.maxHeight, letters, list),
                      onVerticalDragUpdate: (d) => _scrubTo(d.localPosition.dy, box.maxHeight, letters, list),
                      onTapDown: (d) => _scrubTo(d.localPosition.dy, box.maxHeight, letters, list),
                      onVerticalDragEnd: (_) => setState(() => scrubLetter = null),
                      onTapUp: (_) => setState(() => scrubLetter = null),
                      child: SizedBox(
                        width: 28,
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.spaceEvenly,
                          children: [
                            for (final l in letters)
                              Text(
                                l,
                                style: R.mono(
                                  l == scrubLetter ? 13 : 9.5,
                                  color: l == scrubLetter ? p.primary : p.muted,
                                  w: FontWeight.w700,
                                ),
                              ),
                          ],
                        ),
                      ),
                    ),
                  ),
              ],
            ),
          ),
          const SizedBox(height: 8),
          // search sits in the thumb zone; keyboard only on tap
          Padding(
            padding: const EdgeInsets.only(left: 4, right: 10),
            child: Panel(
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
                        hintText: 'search apps',
                        hintStyle: R.mono(15, color: p.muted.withValues(alpha: 0.6)),
                      ),
                      onChanged: (v) => setState(() => q = v.trim().toLowerCase()),
                      onSubmitted: (_) {
                        if (list.isNotEmpty) widget.onLaunch(list.first);
                      },
                    ),
                  ),
                  if (q.isNotEmpty)
                    GestureDetector(
                      onTap: () {
                        ctrl.clear();
                        setState(() => q = '');
                      },
                      child: Text('✕', style: R.mono(14, color: p.muted)),
                    )
                  else
                    Text('検索', style: R.jp(12, color: p.muted)),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _Tile extends StatelessWidget {
  const _Tile({required this.app, required this.onTap, required this.onLong, this.cursor = false});
  final App app;
  final bool cursor;
  final VoidCallback onTap, onLong;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      onLongPress: onLong,
      child: Container(
        margin: const EdgeInsets.all(3),
        decoration: BoxDecoration(
          color: p.primary.withValues(alpha: cursor ? R.selectedFill : 0),
          border: Border.all(color: cursor ? p.primary : Colors.transparent),
          borderRadius: BorderRadius.circular(R.radius),
        ),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Tinted(icon: app.icon, size: 46),
            const SizedBox(height: 6),
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 2),
              child: Text(
                app.label,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.center,
                style: R.mono(10.5, color: p.fg.withValues(alpha: 0.9)),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
