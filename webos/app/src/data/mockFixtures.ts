import type {
  AccountProfile,
  ChannelSummary,
  CommentItem,
  HomeResponse,
  LanCastStatus,
  LibraryData,
  LiveChatMessage,
  PlaylistSummary,
  SearchResponse,
  VideoDetails,
  VideoItem,
} from '../types';

function makeThumb(
  bg1: string,
  bg2: string,
  accent: string,
  label: string,
  subtitle: string,
  w = 640,
  h = 360
): string {
  const safeLabel = label.replace(/[<>&"]/g, '');
  const safeSub = subtitle.replace(/[<>&"]/g, '');
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${w} ${h}">` +
    `<defs>` +
    `<linearGradient id="g" x1="0" y1="0" x2="1" y2="1">` +
    `<stop offset="0%" stop-color="${bg1}"/>` +
    `<stop offset="100%" stop-color="${bg2}"/>` +
    `</linearGradient>` +
    `<radialGradient id="r" cx="76%" cy="32%" r="58%">` +
    `<stop offset="0%" stop-color="${accent}" stop-opacity="0.58"/>` +
    `<stop offset="100%" stop-color="${bg2}" stop-opacity="0"/>` +
    `</radialGradient>` +
    `</defs>` +
    `<rect width="${w}" height="${h}" fill="url(#g)"/>` +
    `<rect width="${w}" height="${h}" fill="url(#r)"/>` +
    `<circle cx="${Math.round(w * 0.78)}" cy="${Math.round(h * 0.36)}" r="${Math.round(h * 0.24)}" fill="${accent}" fill-opacity="0.22"/>` +
    `<path d="M0 ${Math.round(h * 0.72)} Q ${Math.round(w * 0.3)} ${Math.round(h * 0.56)} ${Math.round(w * 0.62)} ${Math.round(h * 0.74)} T ${w} ${Math.round(h * 0.62)} L ${w} ${h} L 0 ${h} Z" fill="#000000" fill-opacity="0.32"/>` +
    `<text x="${Math.round(w * 0.07)}" y="${Math.round(h * 0.48)}" fill="#FFFFFF" font-family="sans-serif" font-weight="800" font-size="${Math.round(Math.min(w, h) * 0.12)}" letter-spacing="-0.5">${safeLabel}</text>` +
    `<text x="${Math.round(w * 0.07)}" y="${Math.round(h * 0.57)}" fill="#E5E5E5" fill-opacity="0.88" font-family="sans-serif" font-weight="600" font-size="${Math.round(Math.min(w, h) * 0.058)}">${safeSub}</text>` +
    `</svg>`;
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;
}

function makeAvatar(bg: string, initials: string): string {
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96">` +
    `<circle cx="48" cy="48" r="48" fill="${bg}"/>` +
    `<text x="48" y="57" text-anchor="middle" fill="#FFFFFF" font-family="sans-serif" font-weight="700" font-size="34">${initials}</text>` +
    `</svg>`;
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;
}

export const MOCK_CHANNELS: ChannelSummary[] = [
  {
    id: 'UC_vn_tech',
    name: 'Tinh Tế TV',
    handle: '@tinhtetv',
    avatar: makeAvatar('#1565C0', 'TT'),
    banner: makeThumb('#0E1E36', '#1A2D4F', '#3EA6FF', 'TINH TẾ TV', 'Công nghệ & Trải nghiệm 4K HDR', 1600, 320),
    subscriberText: '2,4 Tr người đăng ký',
    videoCountText: '1.842 video',
    description: 'Kênh đánh giá TV OLED, âm thanh rạp phim và công nghệ hình ảnh mới nhất tại Việt Nam.',
    isSubscribed: true,
    notify: 'all',
    hasNewContent: true,
  },
  {
    id: 'UC_cinematic_vn',
    name: 'Sài Gòn Cinematic',
    handle: '@sgcinematic',
    avatar: makeAvatar('#B71C1C', 'SC'),
    banner: makeThumb('#1C1018', '#3B1422', '#FF0033', 'SÀI GÒN CINEMATIC', 'Phim tài liệu đường phố 4K 60fps', 1600, 320),
    subscriberText: '980 N người đăng ký',
    videoCountText: '412 video',
    description: 'Những thước phim 4K60 HDR về đêm, kiến trúc và nhịp sống đô thị.',
    isSubscribed: true,
    notify: 'personalized',
    hasNewContent: true,
  },
  {
    id: 'UC_lofi_night',
    name: 'Đêm Acoustic',
    handle: '@demacoustic',
    avatar: makeAvatar('#00695C', 'DA'),
    banner: makeThumb('#071F1D', '#103D39', '#00BFA5', 'ĐÊM ACOUSTIC', 'Nhạc thư giãn Hi-Res không lời', 1600, 320),
    subscriberText: '1,3 Tr người đăng ký',
    videoCountText: '295 video',
    description: 'Playlist nhạc nhẹ phòng khách, âm thanh chuẩn OLED Black nghe khuya.',
    isSubscribed: true,
    notify: 'none',
    hasNewContent: false,
  },
  {
    id: 'UC_nature_hdr',
    name: 'Khám Phá HDR',
    handle: '@khamphahdr',
    avatar: makeAvatar('#2E7D32', 'KH'),
    banner: makeThumb('#0A1C0E', '#173A1D', '#2BA640', 'KHÁM PHÁ HDR', 'Thiên nhiên Việt Nam 4K Dolby Vision', 1600, 320),
    subscriberText: '640 N người đăng ký',
    videoCountText: '188 video',
    description: 'Quay tại Hà Giang, Đà Lạt, Phú Quốc và Sơn Đoòng ở chuẩn 4K60.',
    isSubscribed: false,
    notify: 'none',
    hasNewContent: true,
  },
];

export const MOCK_VIDEOS: VideoItem[] = [
  {
    id: 'v_oled_4k',
    title: 'Đánh giá LG OLED C4 sau 6 tháng: Chế độ OLED Black trên TV 4K HDR có thật sự khác biệt?',
    originalTitle: 'STOP! LG OLED C4 SHOCKING 6-MONTH REVIEW!!',
    deArrowApplied: true,
    channelId: 'UC_vn_tech',
    channelName: 'Tinh Tế TV',
    channelAvatar: MOCK_CHANNELS[0].avatar,
    thumbnail: makeThumb('#0B1628', '#14294A', '#3EA6FF', 'OLED 4K HDR', 'Đánh giá chuyên sâu sau 6 tháng'),
    durationSec: 1124,
    durationText: '18:44',
    viewsText: '412 N lượt xem',
    publishedText: '2 ngày trước',
    resumeSec: 342,
    badges: ['4K', 'HDR'],
  },
  {
    id: 'v_saigon_rain',
    title: 'Sài Gòn đêm mưa 4K 60fps — Đi bộ quanh Nhà thờ Đức Bà & Nguyễn Huệ (Âm thanh thực tế)',
    channelId: 'UC_cinematic_vn',
    channelName: 'Sài Gòn Cinematic',
    channelAvatar: MOCK_CHANNELS[1].avatar,
    thumbnail: makeThumb('#1A0D18', '#331227', '#FF0033', 'SÀI GÒN 4K60', 'Phố đi bộ sau cơn mưa đêm'),
    durationSec: 2480,
    durationText: '41:20',
    viewsText: '1,2 Tr lượt xem',
    publishedText: '5 ngày trước',
    badges: ['4K', '60fps'],
  },
  {
    id: 'v_hagiang_hdr',
    title: 'Hà Giang mùa hoa tam giác mạch — Thước phim flycam 4K chuẩn màu BT.2020',
    channelId: 'UC_nature_hdr',
    channelName: 'Khám Phá HDR',
    channelAvatar: MOCK_CHANNELS[3].avatar,
    thumbnail: makeThumb('#0C2113', '#1D3E25', '#2BA640', 'HÀ GIANG', 'Flycam thiên nhiên 4K BT.2020'),
    durationSec: 1455,
    durationText: '24:15',
    viewsText: '856 N lượt xem',
    publishedText: '1 tuần trước',
    resumeSec: 710,
    badges: ['4K', 'HDR'],
  },
  {
    id: 'v_acoustic_mix',
    title: 'Nhạc Acoustic phòng khách buổi tối | Tuyển tập 2 giờ không quảng cáo cho màn hình OLED',
    channelId: 'UC_lofi_night',
    channelName: 'Đêm Acoustic',
    channelAvatar: MOCK_CHANNELS[2].avatar,
    thumbnail: makeThumb('#081E1E', '#12383A', '#00BFA5', 'ACOUSTIC', 'Phiên nghe đêm · 2 giờ liền mạch'),
    durationSec: 7200,
    durationText: '2:00:00',
    viewsText: '2,8 Tr lượt xem',
    publishedText: '3 tuần trước',
    isWatched: true,
    badges: ['Hi-Res'],
  },
  {
    id: 'v_live_radio',
    title: 'Trực tiếp: Lo-Fi Beats Việt Nam 24/7 — Học tập, thư giãn, màn hình tối bảo vệ OLED',
    channelId: 'UC_lofi_night',
    channelName: 'Đêm Acoustic',
    channelAvatar: MOCK_CHANNELS[2].avatar,
    thumbnail: makeThumb('#140F2D', '#26184C', '#AB47BC', 'LO-FI 24/7', 'Phát trực tiếp · Màn hình tối'),
    durationSec: 0,
    viewsText: '4,8 N đang xem',
    publishedText: 'TRỰC TIẾP',
    isLive: true,
  },
  {
    id: 'v_audio_setup',
    title: 'Cân chỉnh âm thanh Dolby Atmos & eARC trên TV LG webOS 24–26 trong 10 phút',
    channelId: 'UC_vn_tech',
    channelName: 'Tinh Tế TV',
    channelAvatar: MOCK_CHANNELS[0].avatar,
    thumbnail: makeThumb('#1F140A', '#3B2510', '#FFA000', 'ATMOS eARC', 'Cân chỉnh phòng khách chuẩn rạp'),
    durationSec: 648,
    durationText: '10:48',
    viewsText: '189 N lượt xem',
    publishedText: '4 ngày trước',
    badges: ['4K'],
  },
  {
    id: 'v_dalat_mist',
    title: 'Bình minh săn mây Cầu Đất Đà Lạt — Time-lapse 4K HDR không lời bình',
    channelId: 'UC_nature_hdr',
    channelName: 'Khám Phá HDR',
    channelAvatar: MOCK_CHANNELS[3].avatar,
    thumbnail: makeThumb('#1B162C', '#322246', '#F0307E', 'ĐÀ LẠT SỚM', 'Biển mây Cầu Đất · 4K HDR'),
    durationSec: 912,
    durationText: '15:12',
    viewsText: '520 N lượt xem',
    publishedText: '6 ngày trước',
    badges: ['4K', 'HDR'],
  },
  {
    id: 'v_coffee_doc',
    title: 'Hành trình hạt cà phê Tây Nguyên: Từ nông trại đến ly Espresso chuẩn vị',
    channelId: 'UC_cinematic_vn',
    channelName: 'Sài Gòn Cinematic',
    channelAvatar: MOCK_CHANNELS[1].avatar,
    thumbnail: makeThumb('#21150E', '#3D2618', '#FFA000', 'CÀ PHÊ VIỆT', 'Phim tài liệu ngắn 4K'),
    durationSec: 1620,
    durationText: '27:00',
    viewsText: '330 N lượt xem',
    publishedText: '2 tuần trước',
    resumeSec: 180,
    badges: ['4K'],
  },
];

export const MOCK_SHORTS: VideoItem[] = [
  {
    id: 's_1',
    title: 'Mẹo bật chế độ 120Hz siêu mượt trên LG OLED trong 5 giây',
    channelId: 'UC_vn_tech',
    channelName: 'Tinh Tế TV',
    channelAvatar: MOCK_CHANNELS[0].avatar,
    thumbnail: makeThumb('#121B33', '#20325A', '#3EA6FF', '120Hz TIP', 'Cài đặt nhanh', 360, 640),
    durationSec: 42,
    durationText: '0:42',
    viewsText: '640 N lượt xem',
    isShort: true,
  },
  {
    id: 's_2',
    title: 'Đêm phố đi bộ Nguyễn Huệ nhìn từ trên cao #4K',
    channelId: 'UC_cinematic_vn',
    channelName: 'Sài Gòn Cinematic',
    channelAvatar: MOCK_CHANNELS[1].avatar,
    thumbnail: makeThumb('#290F22', '#4D173A', '#FF0033', 'SÀI GÒN', 'Góc nhìn flycam', 360, 640),
    durationSec: 55,
    durationText: '0:55',
    viewsText: '1,1 Tr lượt xem',
    isShort: true,
  },
  {
    id: 's_3',
    title: 'Mây tràn qua đỉnh Mã Pí Lèng lúc 5 giờ sáng',
    channelId: 'UC_nature_hdr',
    channelName: 'Khám Phá HDR',
    channelAvatar: MOCK_CHANNELS[3].avatar,
    thumbnail: makeThumb('#0F281A', '#1B4930', '#2BA640', 'MÃ PÍ LÈNG', 'Thiên nhiên 4K', 360, 640),
    durationSec: 38,
    durationText: '0:38',
    viewsText: '920 N lượt xem',
    isShort: true,
  },
  {
    id: 's_4',
    title: 'Hợp âm guitar Acoustic nghe một lần là ghiền',
    channelId: 'UC_lofi_night',
    channelName: 'Đêm Acoustic',
    channelAvatar: MOCK_CHANNELS[2].avatar,
    thumbnail: makeThumb('#0C2728', '#154648', '#00BFA5', 'ACOUSTIC', 'Đêm khuya', 360, 640),
    durationSec: 49,
    durationText: '0:49',
    viewsText: '430 N lượt xem',
    isShort: true,
  },
];

export const MOCK_PLAYLISTS: PlaylistSummary[] = [
  {
    id: 'PL_4k_demo',
    title: 'Bộ sưu tập 4K HDR thử TV OLED',
    author: 'MyTube',
    thumbnail: MOCK_VIDEOS[0].thumbnail,
    videoCount: 12,
    isLocal: true,
    isSaved: true,
    description: 'Các video 4K60 HDR chuẩn màu để kiểm tra độ tương phản đen tuyệt đối.',
    updatedText: 'Cập nhật hôm qua',
  },
  {
    id: 'PL_night_music',
    title: 'Nhạc phòng khách nghe khuya',
    author: 'Đêm Acoustic',
    thumbnail: MOCK_VIDEOS[3].thumbnail,
    videoCount: 28,
    isSaved: true,
    description: 'Nhạc không lời êm dịu, tối ưu chế độ Audio-only + màn hình chờ OLED.',
    updatedText: 'Cập nhật 3 ngày trước',
  },
];

export const MOCK_HOME: HomeResponse = {
  chips: [
    { id: 'all', label: 'Tất cả' },
    { id: 'music', label: 'Âm nhạc' },
    { id: 'gaming', label: 'Trò chơi' },
    { id: 'news', label: 'Tin tức' },
    { id: 'sports', label: 'Thể thao' },
    { id: 'live', label: 'Trực tiếp' },
    { id: 'learning', label: 'Học tập' },
  ],
  shelves: [
    {
      id: 'shelf_continue',
      title: 'Dành cho bạn',
      kind: 'videos',
      items: MOCK_VIDEOS.slice(0, 6),
    },
    {
      id: 'shelf_shorts',
      title: 'Shorts',
      kind: 'shorts',
      items: MOCK_SHORTS,
    },
    {
      id: 'shelf_music',
      title: 'Âm nhạc',
      kind: 'videos',
      items: [MOCK_VIDEOS[3], MOCK_VIDEOS[4], MOCK_VIDEOS[5], MOCK_VIDEOS[1], MOCK_VIDEOS[7]],
    },
    {
      id: 'shelf_gaming',
      title: 'Trò chơi & Công nghệ',
      kind: 'videos',
      items: [MOCK_VIDEOS[0], MOCK_VIDEOS[5], MOCK_VIDEOS[2], MOCK_VIDEOS[6], MOCK_VIDEOS[1]],
    },
    {
      id: 'shelf_hdr',
      title: 'Tin tức & Khám phá 4K HDR',
      kind: 'videos',
      items: [MOCK_VIDEOS[2], MOCK_VIDEOS[6], MOCK_VIDEOS[1], MOCK_VIDEOS[0], MOCK_VIDEOS[7]],
    },
    {
      id: 'shelf_live',
      title: 'Trực tiếp',
      kind: 'live',
      items: [MOCK_VIDEOS[4], MOCK_VIDEOS[3], MOCK_VIDEOS[5], MOCK_VIDEOS[1]],
    },
  ],
  source: 'mock',
};

export function buildMockWatchDetails(videoId: string): VideoDetails {
  const video =
    MOCK_VIDEOS.find((v) => v.id === videoId) ??
    MOCK_SHORTS.find((v) => v.id === videoId) ??
    MOCK_VIDEOS[0];

  const duration = video.durationSec > 0 ? video.durationSec : 1124;
  return {
    video: { ...video, durationSec: duration },
    description:
      `${video.title}\n\n` +
      `Trình phát MyTube đang chạy ở chế độ xem không quảng cáo với SponsorBlock 11 danh mục, ` +
      `DeArrow chống clickbait, Return YouTube Dislike, biểu đồ Most Replayed và phụ đề khử lặp kiểu SmartTube.\n\n` +
      `00:00 Giới thiệu & tổng quan\n` +
      `02:45 Độ sáng & màu đen tuyệt đối OLED\n` +
      `06:10 Thử nghiệm nội dung 4K60 HDR thực tế\n` +
      `11:20 Đo công suất, nhiệt độ & chống burn-in\n` +
      `15:40 Kết luận & khuyến nghị thiết lập`,
    likesText: '18,4 N',
    likeCount: 18420,
    subscriberText: '2,4 Tr người đăng ký',
    isSubscribed: true,
    isLive: Boolean(video.isLive),
    isAudioAvailable: true,
    streams: [
      {
        id: 'vp9_2160',
        url: '',
        mimeType: 'video/webm',
        codecs: 'vp09.02.51.10',
        width: 3840,
        height: 2160,
        fps: 60,
        bitrate: 18_500_000,
        qualityLabel: '2160p60 HDR',
        isVideoOnly: true,
        isHdr: true,
        colorInfo: { primaries: 'BT.2020', transfer: 'PQ', matrix: 'BT.2020', isHdr: true },
      },
      {
        id: 'vp9_1080',
        url: '',
        mimeType: 'video/webm',
        codecs: 'vp09.00.41.08',
        width: 1920,
        height: 1080,
        fps: 60,
        bitrate: 6_200_000,
        qualityLabel: '1080p60',
        isVideoOnly: true,
      },
      {
        id: 'aac_128',
        url: '',
        mimeType: 'audio/mp4',
        codecs: 'mp4a.40.2',
        bitrate: 128_000,
        audioLabel: 'Tiếng Việt (AAC)',
        language: 'vi',
        isAudioOnly: true,
      },
    ],
    captions: [
      { id: 'vi', url: '', languageCode: 'vi', name: 'Tiếng Việt (Tự động)', isAutoGenerated: true },
      { id: 'en', url: '', languageCode: 'en', name: 'English' },
    ],
    chapters: [
      { title: 'Giới thiệu & tổng quan', startSec: 0, endSec: Math.round(duration * 0.15) },
      { title: 'Độ sáng & màu đen tuyệt đối OLED', startSec: Math.round(duration * 0.15), endSec: Math.round(duration * 0.34) },
      { title: 'Thử nghiệm nội dung 4K60 HDR', startSec: Math.round(duration * 0.34), endSec: Math.round(duration * 0.62) },
      { title: 'Đo nhiệt độ & chống burn-in', startSec: Math.round(duration * 0.62), endSec: Math.round(duration * 0.84) },
      { title: 'Kết luận & khuyến nghị', startSec: Math.round(duration * 0.84), endSec: duration },
    ],
    heatmap: Array.from({ length: 48 }, (_, i) => {
      const t = i / 47;
      const peak1 = Math.exp(-Math.pow((t - 0.38) / 0.09, 2)) * 0.88;
      const peak2 = Math.exp(-Math.pow((t - 0.72) / 0.11, 2)) * 0.64;
      const base = 0.14 + Math.sin(i * 0.85) * 0.06;
      return {
        startSec: (i / 48) * duration,
        endSec: ((i + 1) / 48) * duration,
        intensity: Math.max(0.05, Math.min(1, base + peak1 + peak2)),
      };
    }),
    sponsorSegments: [
      { uuid: 'sp_intro', category: 'intro', startSec: 4, endSec: Math.round(duration * 0.045), actionType: 'skip' },
      { uuid: 'sp_sponsor', category: 'sponsor', startSec: Math.round(duration * 0.21), endSec: Math.round(duration * 0.28), actionType: 'skip' },
      { uuid: 'sp_interact', category: 'interaction', startSec: Math.round(duration * 0.56), endSec: Math.round(duration * 0.59), actionType: 'mute' },
      { uuid: 'sp_self', category: 'selfpromo', startSec: Math.round(duration * 0.78), endSec: Math.round(duration * 0.82), actionType: 'skip' },
      { uuid: 'sp_outro', category: 'outro', startSec: Math.round(duration * 0.94), endSec: duration, actionType: 'skip' },
    ],
    dislikeInfo: { likes: 18420, dislikes: 312, rating: 4.92, viewCount: 412000 },
    related: MOCK_VIDEOS.filter((v) => v.id !== video.id).slice(0, 6),
    endScreens: MOCK_VIDEOS.filter((v) => v.id !== video.id).slice(0, 2).map((v) => ({
      id: v.id,
      kind: 'video',
      title: v.title,
      subtitle: v.channelName,
      thumbnail: v.thumbnail,
    })),
    clientUsed: 'VISIONOS_HLS (mock)',
  };
}

export const MOCK_COMMENTS: CommentItem[] = [
  {
    id: 'c1',
    author: 'Minh Quân',
    avatar: makeAvatar('#283593', 'MQ'),
    text: 'Giao diện trên LG OLED C4 mượt kinh khủng, màu đen tuyệt đối kết hợp seekbar có SponsorBlock tiện thực sự!',
    publishedText: '6 giờ trước',
    likesText: '428',
    replyCount: 12,
    isPinned: true,
    timestampSec: 370,
  },
  {
    id: 'c2',
    author: 'Thảo Vy',
    avatar: makeAvatar('#AD1457', 'TV'),
    text: 'Phần so sánh màu ở 06:10 quá rõ ràng. Nhờ biểu đồ Most Replayed mà bấm đúng đoạn cần xem luôn.',
    publishedText: '1 ngày trước',
    likesText: '195',
    replyCount: 4,
    isHearted: true,
    timestampSec: 370,
  },
  {
    id: 'c3',
    author: 'Hoàng Nam',
    avatar: makeAvatar('#00695C', 'HN'),
    text: 'Rất thích nút màu xanh dương bật Stats for Nerds trực tiếp trên remote LG, quá tiện theo dõi VP9/AV1.',
    publishedText: '2 ngày trước',
    likesText: '87',
  },
];

export const MOCK_CHAT: LiveChatMessage[] = [
  { id: 'm1', author: 'Đêm Acoustic', text: 'Chào cả nhà! Đêm nay bật OLED Black nghe nhạc cho dịu mắt nhé.', role: 'owner', timestampText: '22:10' },
  { id: 'm2', author: 'Ngọc Anh', text: 'Âm thanh sạch, không có quảng cáo giữa bài thật sự dễ chịu.', role: 'member', timestampText: '22:11' },
  { id: 'm3', author: 'Điều phối viên', text: 'Nhấn Back để ẩn khung chat bất kỳ lúc nào.', role: 'moderator', timestampText: '22:12' },
  { id: 'm4', author: 'Trung Kiên', text: 'Đang phát trên LG C3 65 inch cực nét luôn.', role: 'viewer', timestampText: '22:13' },
];

export const MOCK_SEARCH: SearchResponse = {
  items: MOCK_VIDEOS,
  channels: MOCK_CHANNELS.slice(0, 2),
  playlists: MOCK_PLAYLISTS,
};

export const MOCK_LIBRARY: LibraryData = {
  history: [MOCK_VIDEOS[0], MOCK_VIDEOS[2], MOCK_VIDEOS[7], MOCK_VIDEOS[3]],
  watchLater: [MOCK_VIDEOS[1], MOCK_VIDEOS[5]],
  liked: [MOCK_VIDEOS[0], MOCK_VIDEOS[1], MOCK_VIDEOS[3]],
  favorites: [MOCK_VIDEOS[2], MOCK_VIDEOS[6]],
  savedPlaylists: MOCK_PLAYLISTS,
  localPlaylists: MOCK_PLAYLISTS.slice(0, 1),
  blockedChannels: [],
};

export const MOCK_ACCOUNT: AccountProfile = {
  signedIn: false,
};

export const MOCK_LAN_CAST: LanCastStatus = {
  running: true,
  url: 'http://192.168.1.24:17920/a9f3c7e1b2d44890fa12cd34ef567890ab12cd34ef567890',
  ip: '192.168.1.24',
  port: 17920,
  connectedClients: 0,
};
