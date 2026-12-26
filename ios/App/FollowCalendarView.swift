import SwiftUI
import CatTVCore

private struct Broadcast: Identifiable {
    let id: String
    let entry: LibraryEntry
    let day: Date
    let season: Int
    let episode: TMDBEpisode
    let progress: Int?
    var label: String { "\(MediaSeason.caption(season)) · 第\(episode.number)集" }
}

private struct BroadcastGroup: Identifiable {
    struct Key: Hashable {
        let entry: String
        let season: Int
        let day: Date?
    }
    let id: Key
    let first: Broadcast
    let items: [Broadcast]

    static func grouped(_ rows: [Broadcast], byDay: Bool) -> [Self] {
        let groups = Dictionary(grouping: rows) {
            Key(entry: $0.entry.id, season: $0.season, day: byDay ? $0.day : nil)
        }
        return groups.compactMap { pair -> Self? in
            let sorted = pair.value.sorted { $0.episode.number < $1.episode.number }
            guard let first = sorted.first else { return nil }
            return Self(id: pair.key, first: first, items: sorted)
        }.sorted {
            if $0.first.day != $1.first.day { return $0.first.day < $1.first.day }
            return $0.first.id < $1.first.id
        }
    }
}

@MainActor
struct FollowCalendarView: View {
    @EnvironmentObject private var library: UserLibrary
    @Environment(\.dynamicTypeSize) private var typeSize
    @AppStorage("CatTV.tmdbRevision") private var revision = 0
    @State private var selected = BroadcastMonth.calendar.startOfDay(for: Date())
    @State private var events = [Broadcast]()
    @State private var issues = [String: String]()
    @State private var marks = UserDefaults.standard.dictionary(forKey: "CatTV.broadcastMarks") as? [String: Bool] ?? [:]
    private enum WatchFilter: String, CaseIterable {
        case all = "全部", pending = "待看", watched = "已看"
    }
    @State private var filter = WatchFilter.all
    @State private var choices = [BroadcastGroup.Key: String]()
    @State private var loading = false
    @State private var tokenMissing = false
    @State private var upcomingSelection = UUID()
    @State private var refresh = UUID()

    private var calendar: Calendar { BroadcastMonth.calendar }
    private func watched(_ item: Broadcast) -> Bool { marks[item.id] ?? ((item.progress ?? 0) >= 95) }

    var body: some View {
        GeometryReader { proxy in
            ScrollViewReader { reader in
                ScrollView {
                    let wide = proxy.size.width >= 720 && !typeSize.isAccessibilitySize
                    VStack(alignment: .leading, spacing: 16) {
                        heading
                        if library.following.isEmpty {
                            Label("还没有追剧。在影片详情点「追剧」即可加入。", systemImage: "star")
                        } else {
                            if loading { ProgressView("正在读取播出日期…") }
                            if tokenMissing {
                                Text("没有可用的 TMDB 读取令牌，无法查询分集排期。")
                                NavigationLink("TMDB 设置") { TMDBSettings() }
                            }
                            if wide {
                                HStack(alignment: .top, spacing: 22) {
                                    VStack(spacing: 18) {
                                        month
                                        upcoming
                                    }.frame(width: min(420, max(305, proxy.size.width * 0.34)))
                                    agenda(wide: true).frame(maxWidth: .infinity, alignment: .leading)
                                }
                            } else {
                                month
                                agenda(wide: false)
                            }
                            if !issues.isEmpty {
                                DisclosureGroup("排期缺失或不完整 · \(issues.count) 部") {
                                    ForEach(library.following) { entry in
                                        if let reason = issues[entry.id] {
                                            NavigationLink {
                                                DetailView(summary: entry.video, source: entry.source)
                                            } label: {
                                                Text(entry.video.name + " · " + reason).frame(maxWidth: .infinity, alignment: .leading)
                                            }.padding(.vertical, 6)
                                        }
                                    }
                                }
                            }
                            Text("按 TMDB 匹配季的播出日统计，片源上架时间可能不同。已看依据本机同季同集进度达到 95% 或手动标记。手动标记优先，不改变续播位置。")
                                .font(.footnote).foregroundStyle(.secondary)
                            TMDBCredit()
                        }
                    }.padding().padding(.bottom, 100)
                }
                .onChange(of: selected) { _ in filter = .all }
                .onChange(of: upcomingSelection) { _ in
                    if proxy.size.width < 720 || typeSize.isAccessibilitySize {
                        withAnimation { reader.scrollTo("selectedDay", anchor: .top) }
                    }
                }
            }
        }
        .background(Color(uiColor: .systemGroupedBackground).ignoresSafeArea())
        .navigationTitle("").navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Button { refresh = UUID() } label: { Label("刷新", systemImage: "arrow.clockwise").labelStyle(.titleAndIcon) }
                    .accessibilityLabel("刷新排期")
            }
        }
        .task(id: "\(refresh)-\(revision)") { await load() }
    }

    private func move(_ component: Calendar.Component, _ delta: Int) {
        if let date = calendar.date(byAdding: component, value: delta, to: selected) {
            selected = calendar.startOfDay(for: date)
        }
    }

    private var paper: Color { Color(uiColor: .secondarySystemGroupedBackground) }
    private var blue: LinearGradient {
        LinearGradient(colors: [Color(red: 0.21, green: 0.29, blue: 0.94), Color(red: 0.08, green: 0.14, blue: 0.53)], startPoint: .top, endPoint: .bottom)
    }
    private var today: Date { calendar.startOfDay(for: Date()) }
    private var week: [Broadcast] {
        events.filter { BroadcastMonth.sameWeek($0.day, as: today) }
    }

    private var heading: some View {
        let rows = week
        return HStack(spacing: 12) {
            Text("追更台历").font(.title.bold()).fixedSize(horizontal: true, vertical: false)
            Divider().frame(height: 30)
            VStack(alignment: .leading, spacing: 3) {
                Text("DRAMA DESK CALENDAR  ·  " + String(calendar.component(.year, from: selected)))
                    .font(.system(size: 10, weight: .bold)).tracking(1).foregroundStyle(.orange)
                Text("在追 \(library.following.count) 部 · 本周 \(rows.count) 集 · 已看 \(rows.filter(watched).count)")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }.dynamicTypeSize(...DynamicTypeSize.large)
    }

    private func controls(_ component: Calendar.Component) -> some View {
        let monthly = component == .month
        return HStack(spacing: 0) {
            Button { move(component, -1) } label: {
                Image(systemName: "chevron.left").frame(width: 38, height: 44)
            }.accessibilityLabel(monthly ? "上个月" : "前一天")
            Button { selected = today } label: {
                Text(monthly ? "今" : "今天").frame(width: 40, height: 44)
            }.accessibilityLabel("今天")
            Button { move(component, 1) } label: {
                Image(systemName: "chevron.right").frame(width: 38, height: 44)
            }.accessibilityLabel(monthly ? "下个月" : "后一天")
        }.font(.subheadline.bold()).buttonStyle(.plain).dynamicTypeSize(...DynamicTypeSize.large)
    }

    private var month: some View {
        let cells = BroadcastMonth.displayDays(containing: selected)
        let groups = Dictionary(grouping: events, by: \.day)
        let number = calendar.component(.month, from: selected)
        let count = events.filter { calendar.isDate($0.day, equalTo: selected, toGranularity: .month) }.count
        return VStack(spacing: 9) {
            HStack(spacing: 8) {
                Text(String(number)).font(.system(size: 42, weight: .bold, design: .rounded))
                Rectangle().fill(.white.opacity(0.35)).frame(width: 1, height: 34)
                VStack(alignment: .leading, spacing: 4) {
                    Text(selected.formatted(.dateTime.locale(Locale(identifier: "en_US")).month(.abbreviated).year()).uppercased())
                        .font(.caption.bold()).tracking(1)
                    Text("\(number)月 · \(count) 集排期").font(.caption.bold())
                }.lineLimit(1).minimumScaleFactor(0.65)
                Spacer(minLength: 0)
                controls(.month)
            }.padding(.horizontal, 12).padding(.top, 28).padding(.bottom, 14)
                .foregroundStyle(.white).background(blue)
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 3), count: 7), spacing: 4) {
                ForEach(["一","二","三","四","五","六","日"], id: \.self) { day in
                    Text(day).font(.caption.bold()).foregroundColor(["六","日"].contains(day) ? .orange : .secondary)
                }
                ForEach(cells, id: \.self) { date in
                    if calendar.isDate(date, equalTo: selected, toGranularity: .month) {
                        dayButton(date, items: groups[date] ?? [])
                    } else {
                        Button { selected = date } label: {
                            Text(String(calendar.component(.day, from: date))).font(.subheadline)
                                .foregroundStyle(.tertiary).frame(maxWidth: .infinity, minHeight: 44)
                        }.buttonStyle(.plain).accessibilityLabel(date.formatted(.dateTime.month().day()))
                    }
                }
            }.padding(.horizontal, 8)
            Divider()
            HStack(spacing: 6) {
                Circle().fill(.indigo).frame(width: 6, height: 6)
                Text("有更新")
                Circle().fill(.green).frame(width: 6, height: 6)
                Text("已看完")
                Circle().fill(.orange).frame(width: 6, height: 6)
                Text("今天")
                Spacer(minLength: 0)
                Text("在追 \(library.following.count) 部")
            }.font(.caption2).lineLimit(1).minimumScaleFactor(0.7).padding(.horizontal, 10).padding(.bottom, 12)
        }.background(paper).clipShape(RoundedRectangle(cornerRadius: 18))
            .background(RoundedRectangle(cornerRadius: 18).fill(paper).padding(.horizontal, 4).offset(y: 6))
            .shadow(color: .black.opacity(0.12), radius: 4, y: 4)
            .overlay(alignment: .top) {
                HStack(spacing: 0) {
                    ForEach(0..<7, id: \.self) { _ in
                        Capsule().fill(LinearGradient(colors: [.gray,.white,.gray], startPoint: .leading, endPoint: .trailing))
                            .frame(width: 8, height: 28).shadow(radius: 2, y: 3).frame(maxWidth: .infinity)
                    }
                }.padding(.horizontal, 12).offset(y: -10).accessibilityHidden(true).allowsHitTesting(false)
            }.padding(.top, 10).padding(.bottom, 6).dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    }

    private func dayButton(_ date: Date, items: [Broadcast]) -> some View {
        let active = selected == date
        let done = !items.isEmpty && items.allSatisfy(watched)
        return Button { selected = date } label: {
            VStack(spacing: 2) {
                Text(calendar.component(.day, from: date).description).font(.subheadline.bold())
                Text(items.isEmpty ? " " : done ? "已看" : "\(items.count)集").font(.caption2)
            }.lineLimit(1).minimumScaleFactor(0.6).frame(maxWidth: .infinity, minHeight: 44)
                .foregroundColor(active ? .white : .primary)
                .background(active ? Color.indigo : (done ? Color.green : Color.indigo).opacity(items.isEmpty ? 0 : 0.13), in: RoundedRectangle(cornerRadius: 9))
                .overlay(RoundedRectangle(cornerRadius: 9).stroke(calendar.isDateInToday(date) ? Color.orange : .clear, lineWidth: 2))
        }.buttonStyle(.plain).accessibilityLabel("\(calendar.component(.day, from: date))日，\(items.count)集，已看\(items.filter(watched).count)集")
    }

    private var upcoming: some View {
        let rows = week
        let future = BroadcastGroup.grouped(events.filter { $0.day > today && !watched($0) }, byDay: true)
        return VStack(alignment: .leading, spacing: 10) {
            Text("即将更新").font(.headline)
            HStack {
                metric("本周排期", "\(rows.count)集")
                metric("本周已看", "\(rows.filter(watched).count)/\(rows.count)")
                metric("在追剧集", "\(library.following.count)部")
            }
            if future.isEmpty && !loading && !tokenMissing { Text("暂无已知后续排期").foregroundStyle(.secondary) }
            ForEach(Array(future.prefix(5))) { group in
                let item = group.first
                Button { selected = item.day; upcomingSelection = UUID() } label: {
                    HStack {
                        Text(item.day.formatted(.dateTime.month(.twoDigits).day(.twoDigits))).font(.caption.bold())
                        SearchPoster(address: item.entry.video.poster, site: item.entry.source)
                            .frame(width: 32, height: 44).clipShape(RoundedRectangle(cornerRadius: 5))
                        VStack(alignment: .leading) {
                            Text(item.entry.video.name).font(.subheadline.bold()).lineLimit(1)
                            Text(group.items.count == 1 ? item.label : "\(MediaSeason.caption(item.season)) · 同日更新 \(group.items.count) 集").font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Image(systemName: "chevron.right").font(.caption)
                    }.contentShape(Rectangle())
                }.buttonStyle(.plain)
            }
        }.padding(12).background(paper, in: RoundedRectangle(cornerRadius: 16))
    }

    private func metric(_ name: String, _ value: String) -> some View {
        VStack {
            Text(name).foregroundStyle(.secondary)
            Text(value).bold()
        }.font(.caption).frame(maxWidth: .infinity).padding(.vertical, 6)
            .background(Color.secondary.opacity(0.07), in: RoundedRectangle(cornerRadius: 8))
    }

    private func daySummary(_ rows: [Broadcast]) -> some View {
        let count = Set(rows.map { $0.entry.id }).count
        let delta = calendar.dateComponents([.day], from: today, to: selected).day ?? 0
        let relative = delta == 0 ? "今天" : "\(abs(delta))天" + (delta < 0 ? "前" : "后")
        return HStack(spacing: 8) {
            VStack(spacing: 0) {
                Text("\(calendar.component(.month, from: selected))月").font(.caption2.bold())
                    .frame(width: 46, height: 18).foregroundStyle(.white).background(blue)
                Text(String(calendar.component(.day, from: selected))).font(.title2.bold())
            }.clipShape(RoundedRectangle(cornerRadius: 8))
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(Color.secondary.opacity(0.18)))
            VStack(alignment: .leading, spacing: 4) {
                Text(selected.formatted(.dateTime.weekday(.wide))).font(.headline)
                Text(relative).font(.caption.bold()).foregroundStyle(Color.accentColor)
                Text("更新 \(count) 部 · 已看 \(rows.filter(watched).count)/\(rows.count) 集").font(.caption)
            }
            Spacer(minLength: 0)
            controls(.day)
        }.padding(10).background(paper, in: RoundedRectangle(cornerRadius: 16))
    }

    private func agenda(wide: Bool) -> some View {
        let rows = events.filter { $0.day == selected }
        let visible = rows.filter { row in
            selected > today || filter == .all || watched(row) == (filter == .watched)
        }
        let pending = events.filter {
            $0.day <= today && $0.day != selected && calendar.isDate($0.day, equalTo: selected, toGranularity: .month) && !watched($0)
        }
        return LazyVStack(alignment: .leading, spacing: 12) {
            daySummary(rows).id("selectedDay")
            if rows.isEmpty && !loading && !tokenMissing {
                Text("这一天暂无已知排期").foregroundStyle(.secondary)
            }
            if selected <= today && !rows.isEmpty {
                Picker("当日观看状态", selection: $filter) {
                    ForEach(WatchFilter.allCases, id: \.self) { option in
                        Text(option.rawValue).tag(option)
                    }
                }.pickerStyle(.segmented)
                if visible.isEmpty { Text("当天没有符合筛选的剧集").foregroundStyle(.secondary) }
            }
            section(selected > today ? "计划播出" : "当日更新", visible, byDay: true)
            if !wide { upcoming }
            section("待看续追 · 本月其他日期", pending, byDay: false)
        }
    }

    @ViewBuilder private func section(_ name: String, _ items: [Broadcast], byDay: Bool) -> some View {
        if !items.isEmpty {
            let groups = BroadcastGroup.grouped(items, byDay: byDay)
            HStack {
                Capsule().fill(blue).frame(width: 4, height: 16)
                Text(name).font(.headline)
                Text("\(groups.count) 部 · \(items.count) 集").font(.caption.bold()).foregroundStyle(Color.accentColor)
                Rectangle().fill(.secondary.opacity(0.2)).frame(height: 1)
            }.padding(.top, 6)
            ForEach(groups) { group in ticket(group) }
        }
    }

    private func episodePicker(_ group: BroadcastGroup, current: Broadcast) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(group.items) { episode in
                    let active = episode.id == current.id
                    Button {
                        choices[group.id] = episode.id
                    } label: {
                        HStack(spacing: 4) {
                            if watched(episode) { Image(systemName: "checkmark.circle.fill") }
                            Text("第\(episode.episode.number)集")
                        }.font(.caption.bold()).padding(.horizontal, 10).padding(.vertical, 6)
                            .foregroundColor(active ? .black : .white)
                            .background(.white.opacity(active ? 1 : 0.15), in: Capsule())
                            .frame(minHeight: 44)
                    }.buttonStyle(.plain)
                        .accessibilityValue(episode.day > today ? "计划播出" : (watched(episode) ? "已看" : "待看"))
                        .accessibilityAddTraits(active ? .isSelected : [])
                }
            }
        }
    }

    private func ticket(_ group: BroadcastGroup) -> some View {
        let item = group.items.first { $0.id == choices[group.id] } ?? group.first
        let entry = item.entry
        let done = watched(item)
        let synopsis = HTMLSummary.plainText(entry.video.content)
        let shade = done ? Color(red: 0.08, green: 0.29, blue: 0.27) : Color(red: 0.22, green: 0.27, blue: 0.34)
        return HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 10) {
                NavigationLink {
                    DetailView(summary: entry.video, source: entry.source)
                } label: {
                    HStack(spacing: 12) {
                        SearchPoster(address: entry.video.poster, site: entry.source)
                            .frame(width: 72, height: 108).clipShape(RoundedRectangle(cornerRadius: 9))
                        VStack(alignment: .leading, spacing: 6) {
                            Text(entry.video.name).font(.headline).lineLimit(2)
                            Text(item.label).font(.caption.bold()).padding(.horizontal, 8).padding(.vertical, 4)
                                .background(.white.opacity(0.15), in: Capsule())
                            if !item.episode.name.isEmpty {
                                Text(item.episode.name).font(.subheadline).lineLimit(2)
                            }
                            if !synopsis.isEmpty {
                                Text(synopsis).font(.caption).foregroundStyle(.white.opacity(0.8)).lineLimit(2)
                            }
                            Text(item.day.formatted(.dateTime.year().month().day()) + " · " + entry.source.name)
                                .font(.caption).foregroundStyle(.white.opacity(0.82)).lineLimit(2)
                            Label("查看详情", systemImage: "chevron.right.circle").font(.caption.bold())
                        }
                    }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                }.buttonStyle(.plain)
                if group.items.count > 1 {
                    episodePicker(group, current: item)
                }
                if item.day <= today {
                    if let percent = item.progress { ProgressView(value: Double(percent), total: 100).tint(.white) }
                    HStack {
                        Text((done ? "已看 · " : "待看 · ") + (item.progress.map { "进度 \($0)%" } ?? "暂无匹配进度")).font(.caption)
                        Spacer()
                        Button(done ? "改为待看" : "标记已看") {
                            choices[group.id] = item.id
                            let value = !done
                            marks[item.id] = value == ((item.progress ?? 0) >= 95) ? nil : value
                            UserDefaults.standard.set(marks, forKey: "CatTV.broadcastMarks")
                        }.font(.caption.bold()).buttonStyle(.bordered).tint(.white)
                    }
                }
            }
            if !typeSize.isAccessibilitySize {
                Canvas { context, size in
                    var edge = Path()
                    edge.move(to: .zero)
                    edge.addLine(to: CGPoint(x: 0, y: size.height))
                    context.stroke(edge, with: .color(.white.opacity(0.45)), style: StrokeStyle(lineWidth: 1, dash: [3,3]))
                    var y: CGFloat = 6
                    for n in 0..<120 where y < size.height - 6 {
                        let h: CGFloat = n.isMultiple(of: 3) ? 2 : 1
                        context.fill(Path(CGRect(x: 8, y: y, width: size.width - 8, height: h)), with: .color(.white.opacity(0.72)))
                        y += h + (n.isMultiple(of: 5) ? 3 : 2)
                    }
                }.frame(width: 26).accessibilityHidden(true).allowsHitTesting(false)
            }
        }.padding(12).foregroundStyle(.white)
            .background(LinearGradient(colors: [shade, .black.opacity(0.88)], startPoint: .topLeading, endPoint: .bottomTrailing),
                        in: RoundedRectangle(cornerRadius: 14))
            .overlay(alignment: .trailing) {
                if !typeSize.isAccessibilitySize {
                    VStack {
                        Circle().offset(y: -7)
                        Spacer()
                        Circle().offset(y: 7)
                    }.foregroundStyle(Color(uiColor: .systemGroupedBackground))
                        .frame(width: 14).padding(.trailing, 31).allowsHitTesting(false).accessibilityHidden(true)
                }
            }.clipped()
            .shadow(color: .black.opacity(0.12), radius: 4, y: 3)
    }

    private func load() async {
        let info = MediaInformation()
        loading = true
        choices.removeAll()
        events = []
        issues = [:]
        defer { if !Task.isCancelled { loading = false } }
        guard let client = info.client() else { tokenMissing = true; return }
        tokenMissing = false
        for entry in library.following {
            if Task.isCancelled { return }
            let video = entry.video
            let choice = info.savedSelection(for: video, site: entry.source)
            if choice.originalOnly { issues[entry.id] = "已关闭 TMDB 匹配"; continue }
            do {
                var ref = choice.ref ?? video.automaticTMDB([])
                if ref == nil {
                    let matches = try await client.search(MediaSeason.title(video.name))
                    try Task.checkCancellation()
                    ref = video.automaticTMDB(matches)
                }
                guard let ref else { issues[entry.id] = "请在详情确认 TMDB 匹配"; continue }
                guard ref.kind == .tv else { issues[entry.id] = "电影没有分集排期"; continue }
                let record = library.history.first { $0.id == entry.id }
                var season = choice.manualSeason ? choice.season : video.preferredSeason(available: video.availableSeasons, recent: record?.episodeAddress)
                if season == nil && !choice.manualSeason {
                    let details = try await client.detail(ref)
                    try Task.checkCancellation()
                    let regular = details.seasons.filter { $0.id > 0 }
                    if regular.count == 1 { season = regular.first?.id }
                }
                guard let season else { issues[entry.id] = "请在详情选择季数"; continue }
                let parts = try await client.episodeInfo(series: ref.number, season: season)
                try Task.checkCancellation()
                var progress = [Int: Int]()
                let saved = record?.video ?? video
                for line in saved.lines {
                    for episode in line.episodes {
                        guard let part = MediaSeason.part(episode.name),
                              saved.seasonNumber(of: episode, in: line) == season,
                              let percent = library.percent(source: entry.source, video: saved, episode: episode) else { continue }
                        progress[part] = max(progress[part] ?? 0, percent)
                    }
                }
                let dated = parts.values.compactMap { part -> Broadcast? in
                    guard let date = part.airDay else { return nil }
                    let id = PrivateSettings.key([entry.id, String(ref.number), String(season), String(part.number)])
                    return Broadcast(id: id, entry: entry, day: date, season: season, episode: part, progress: progress[part.number])
                }
                if dated.isEmpty { issues[entry.id] = "本季没有分集播出日期" }
                else if dated.count < parts.count { issues[entry.id] = "部分集数缺少日期" }
                events.append(contentsOf: dated)
                events.sort { $0.day == $1.day ? $0.episode.number < $1.episode.number : $0.day < $1.day }
            } catch {
                if Task.isCancelled { return }
                issues[entry.id] = "排期读取失败，请检查网络及 TMDB 设置"
            }
        }
    }
}
