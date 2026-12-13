import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'widgets.dart';

/// 壁 — wallpaper picker: your own collection plus wallhaven search.
/// Downloads land in the same folder, so they show up under MINE afterwards.
class WallsPage extends StatefulWidget {
  const WallsPage({super.key});
  @override
  State<WallsPage> createState() => _WallsPageState();
}

class _WallsPageState extends State<WallsPage> {
  final tabs = PageController();
  int tab = 0;
  String? dir;
  List<File> mine = [];
  String? busy; // status line while applying / downloading

  @override
  void initState() {
    super.initState();
    _loadMine();
  }

  @override
  void dispose() {
    tabs.dispose();
    super.dispose();
  }

  Future<void> _loadMine() async {
    dir ??= await Native.wallsDir();
    final files =
        Directory(dir!)
            .listSync()
            .whereType<File>()
            .where((f) => RegExp(r'\.(jpe?g|png|webp)$', caseSensitive: false).hasMatch(f.path))
            .toList()
          ..sort((a, b) => b.statSync().modified.compareTo(a.statSync().modified));
    if (mounted) setState(() => mine = files);
  }

  Future<void> _apply(String path) async {
    HapticFeedback.mediumImpact();
    setState(() => busy = 'palette · backdrop…');
    final applying = Store.applyWall(path);
    await Future.delayed(const Duration(milliseconds: 400));
    if (mounted) setState(() => busy = 'cutting subject…');
    final err = await applying;
    if (!mounted) return;
    setState(() => busy = err == null ? null : 'depth: $err');
    if (err == null) Navigator.of(context).maybePop();
  }

  Future<void> _download(_Hit h) async {
    setState(() => busy = 'downloading ${h.res}…');
    try {
      final out = File('$dir/wh-${h.id}${h.ext}');
      if (!out.existsSync()) {
        final req = await HttpClient().getUrl(Uri.parse(h.full));
        final res = await req.close();
        if (res.statusCode != 200) throw 'http ${res.statusCode}';
        await res.pipe(out.openWrite());
      }
      _loadMine();
      await _apply(out.path);
    } catch (e) {
      if (mounted) setState(() => busy = 'download failed: $e');
    }
  }

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final cur = Store.cfg.value.wall;
    return Scaffold(
      backgroundColor: p.bg,
      body: Padding(
        padding: EdgeInsets.fromLTRB(14, safeTop(context) + 10, 14, MediaQuery.viewPaddingOf(context).bottom + 8),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Text('壁', style: R.jp(28, color: p.primary)),
                const SizedBox(width: 12),
                Text('WALLPAPERS', style: R.eyebrow(p.muted, 1.2)),
                const Spacer(),
                for (final (i, name) in [(0, 'MINE'), (1, 'WALLHAVEN')])
                  GestureDetector(
                    onTap: () =>
                        tabs.animateToPage(i, duration: const Duration(milliseconds: 250), curve: Curves.easeOutCubic),
                    child: Container(
                      margin: const EdgeInsets.only(left: 6),
                      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
                      decoration: BoxDecoration(
                        color: p.primary.withValues(alpha: tab == i ? R.selectedFill : 0.04),
                        border: Border.all(color: tab == i ? p.primary : p.muted.withValues(alpha: 0.3)),
                        borderRadius: BorderRadius.circular(R.radius - 2),
                      ),
                      child: Text(name, style: R.eyebrow(tab == i ? p.fg : p.muted, 0.9)),
                    ),
                  ),
              ],
            ),
            if (busy != null)
              Padding(
                padding: const EdgeInsets.only(top: 10),
                child: Row(
                  children: [
                    if (!busy!.contains('failed') && !busy!.startsWith('depth'))
                      Padding(
                        padding: const EdgeInsets.only(right: 10),
                        child: SizedBox.square(
                          dimension: 12,
                          child: CircularProgressIndicator(strokeWidth: 1.5, color: p.primary),
                        ),
                      ),
                    Expanded(
                      child: Text(busy!, style: R.mono(11, color: p.primary)),
                    ),
                  ],
                ),
              ),
            const SizedBox(height: 12),
            Expanded(
              child: PageView(
                controller: tabs,
                onPageChanged: (i) => setState(() => tab = i),
                children: [
                  _grid(p, [
                    for (final f in mine) (FileImage(f) as ImageProvider, f.path == cur, () => _apply(f.path)),
                  ], empty: 'no wallpapers yet · search wallhaven →'),
                  _Wallhaven(onPick: _download),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Portrait thumbnail grid, decoded at thumbnail size only.
Widget _grid(Pal p, List<(ImageProvider, bool, VoidCallback)> items, {String empty = '', ScrollController? scroll}) {
  if (items.isEmpty) {
    return Center(
      child: Text(empty, style: R.mono(12, color: p.muted)),
    );
  }
  return GridView.builder(
    controller: scroll,
    padding: EdgeInsets.zero,
    gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
      crossAxisCount: 3,
      childAspectRatio: 0.5,
      mainAxisSpacing: 8,
      crossAxisSpacing: 8,
    ),
    itemCount: items.length,
    itemBuilder: (_, i) {
      final (img, selected, onTap) = items[i];
      return GestureDetector(
        onTap: onTap,
        child: Container(
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(R.radius),
            border: Border.all(color: selected ? p.primary : p.muted.withValues(alpha: 0.2), width: selected ? 2 : 1),
          ),
          clipBehavior: Clip.antiAlias,
          child: Image(
            image: ResizeImage(img, width: 240, policy: ResizeImagePolicy.fit),
            fit: BoxFit.cover,
            gaplessPlayback: true,
            filterQuality: FilterQuality.medium,
            errorBuilder: (_, _, _) => ColoredBox(color: p.muted.withValues(alpha: 0.1)),
          ),
        ),
      );
    },
  );
}

class _Hit {
  _Hit(this.id, this.thumb, this.full, this.res);
  final String id, thumb, full, res;
  String get ext => full.substring(full.lastIndexOf('.'));
}

/// wallhaven.cc search: safe-for-work only, portrait, at least screen size.
class _Wallhaven extends StatefulWidget {
  const _Wallhaven({required this.onPick});
  final void Function(_Hit) onPick;
  @override
  State<_Wallhaven> createState() => _WallhavenState();
}

class _WallhavenState extends State<_Wallhaven> with AutomaticKeepAliveClientMixin {
  final ctrl = TextEditingController();
  final scroll = ScrollController();
  final hits = <_Hit>[];
  String q = '';
  String sorting = 'toplist';
  int page = 1;
  bool loading = false, end = false;
  String? error;

  @override
  bool get wantKeepAlive => true;

  @override
  void initState() {
    super.initState();
    scroll.addListener(() {
      if (scroll.position.pixels > scroll.position.maxScrollExtent - 600) _more();
    });
    _search();
  }

  @override
  void dispose() {
    ctrl.dispose();
    scroll.dispose();
    super.dispose();
  }

  Future<void> _search() async {
    hits.clear();
    page = 1;
    end = false;
    error = null;
    if (scroll.hasClients) scroll.jumpTo(0);
    await _more();
  }

  static const _clean =
      '-ecchi -lingerie -bikini -swimwear -underwear -panties -nude -cleavage -sexy -stockings -feet -thighs -ass -breasts';

  Future<void> _more() async {
    if (loading || end) return;
    setState(() => loading = true);
    try {
      final uri = Uri.https('wallhaven.cc', '/api/v1/search', {
        // SFW only; wallhaven's SFW still lets suggestive art through, so the
        // usual suspects are excluded by tag as well
        'q': '$q $_clean'.trim(),
        'categories': '110',
        'purity': '100',
        'ratios': 'portrait',
        'atleast': '1080x2160',
        'sorting': q.isEmpty ? sorting : 'relevance',
        'page': '$page',
      });
      final client = HttpClient()..connectionTimeout = const Duration(seconds: 8);
      final res = await (await client.getUrl(uri)).close();
      final body = await res.transform(utf8.decoder).join();
      client.close();
      if (res.statusCode != 200) throw 'http ${res.statusCode}';
      final data = (jsonDecode(body)['data'] as List).cast<Map>();
      if (data.isEmpty) end = true;
      hits.addAll([for (final d in data) if (d['purity'] == 'sfw') _Hit(d['id'], d['thumbs']['small'], d['path'], d['resolution'])]);
      page++;
    } catch (e) {
      error = '$e';
    }
    if (mounted) setState(() => loading = false);
  }

  @override
  Widget build(BuildContext context) {
    super.build(context);
    final p = Pal.of(context);
    return Column(
      children: [
        Panel(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 2),
          child: Row(
            children: [
              Text('探', style: R.jp(14, color: p.primary)),
              const SizedBox(width: 10),
              Expanded(
                child: TextField(
                  controller: ctrl,
                  style: R.mono(14, color: p.fg),
                  cursorColor: p.primary,
                  textInputAction: TextInputAction.search,
                  decoration: InputDecoration(
                    border: InputBorder.none,
                    hintText: 'search wallhaven…',
                    hintStyle: R.mono(14, color: p.muted.withValues(alpha: 0.6)),
                  ),
                  onSubmitted: (v) {
                    q = v.trim();
                    _search();
                  },
                ),
              ),
            ],
          ),
        ),
        if (q.isEmpty)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Row(
              children: [
                for (final s in ['toplist', 'hot', 'random', 'date_added'])
                  GestureDetector(
                    onTap: () {
                      sorting = s;
                      _search();
                    },
                    child: Padding(
                      padding: const EdgeInsets.only(right: 14, top: 4, bottom: 4),
                      child: Text(
                        s.replaceAll('_', ' ').toUpperCase(),
                        style: R.eyebrow(sorting == s ? p.primary : p.muted, 0.9),
                      ),
                    ),
                  ),
              ],
            ),
          ),
        const SizedBox(height: 8),
        Expanded(
          child: error != null && hits.isEmpty
              ? Center(
                  child: Text('wallhaven: $error', style: R.mono(11, color: p.urgent)),
                )
              : _grid(
                  p,
                  [for (final h in hits) (NetworkImage(h.thumb) as ImageProvider, false, () => widget.onPick(h))],
                  empty: loading ? 'searching…' : 'nothing found',
                  scroll: scroll,
                ),
        ),
      ],
    );
  }
}
