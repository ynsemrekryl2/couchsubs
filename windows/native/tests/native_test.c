/* SPDX-License-Identifier: AGPL-3.0-only */
/* couchsubs_native için testler. Kullanım: couchsubs_native_test <sample-1080p.h264>
 * (remoteplay/Tests/RemotePlayTests/Fixtures altındaki ffmpeg testsrc2, 6 kare, Annex-B). */

#include "../couchsubs_native.c"

#include <chiaki/sock.h>
#include <chiaki/takion.h>

#include <errno.h>
#ifndef _WIN32
#include <sys/select.h>
#include <sys/socket.h>
#include <unistd.h>
#endif

/* libchiaki regist.c REGIST_PORT (kayıt araması UDP, istek TCP). */
#define REGIST_PORT_TEST 9295

static int failures = 0;

#define CHECK(cond) do { \
	if(!(cond)) { fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); failures++; } \
} while(0)

/* --- Annex-B'yi PS5'in gönderdiği gibi erişim birimlerine (kare) böler --- */

typedef struct {
	size_t start, end; /* başlangıç kodundan sonraki NAL baytları */
} nal_range;

static size_t find_nals(const uint8_t *data, size_t size, nal_range *out, size_t max)
{
	size_t count = 0;
	size_t i = 0;
	size_t starts[4096];
	while(i + 3 <= size && count < max)
	{
		if(data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1)
		{
			starts[count++] = i + 3;
			i += 3;
		}
		else
			i++;
	}
	for(size_t n = 0; n < count; n++)
	{
		size_t end = n + 1 < count ? starts[n + 1] - 3 : size;
		if(n + 1 < count && end > starts[n] && data[end - 1] == 0)
			end--;
		out[n].start = starts[n];
		out[n].end = end;
	}
	return count;
}

typedef struct {
	uint8_t *data;
	size_t size;
} unit;

static size_t access_units(const uint8_t *data, size_t size, unit *units, size_t max)
{
	static nal_range nals[4096];
	size_t nal_count = find_nals(data, size, nals, 4096);
	size_t count = 0;
	uint8_t *current = malloc(size + 4 * nal_count + 64);
	size_t current_size = 0;
	bool has_slice = false;
	for(size_t n = 0; n < nal_count; n++)
	{
		int type = data[nals[n].start] & 0x1f;
		bool is_slice = type == 1 || type == 5;
		if((type == 7 || type == 9 || is_slice) && has_slice && count < max)
		{
			units[count].data = current;
			units[count].size = current_size;
			count++;
			current = malloc(size + 4 * nal_count + 64);
			current_size = 0;
			has_slice = false;
		}
		static const uint8_t code[4] = { 0, 0, 0, 1 };
		memcpy(current + current_size, code, 4);
		current_size += 4;
		memcpy(current + current_size, data + nals[n].start, nals[n].end - nals[n].start);
		current_size += nals[n].end - nals[n].start;
		has_slice = has_slice || is_slice;
	}
	if(current_size && count < max)
	{
		units[count].data = current;
		units[count].size = current_size;
		count++;
	}
	else
		free(current);
	return count;
}

static uint8_t *read_file(const char *path, size_t *size)
{
	FILE *f = fopen(path, "rb");
	if(!f)
		return NULL;
	fseek(f, 0, SEEK_END);
	long length = ftell(f);
	fseek(f, 0, SEEK_SET);
	uint8_t *data = malloc((size_t)length + AV_INPUT_BUFFER_PADDING_SIZE);
	if(data && fread(data, 1, (size_t)length, f) != (size_t)length)
	{
		free(data);
		data = NULL;
	}
	fclose(f);
	*size = (size_t)length;
	return data;
}

/* --- Testler --- */

static void check_frame(cs_decoder *decoder)
{
	CHECK(cs_decoder_convert(decoder, decoder->frame));
	CHECK(decoder->width == 1920);
	CHECK(decoder->height == 1080);
	CHECK(decoder->stride >= 1920 * 4);
	/* testsrc2 karesi tek renk değildir; dönüşüm gerçekten piksel yazmış olmalı. */
	const uint8_t *row = decoder->bgra + (size_t)decoder->stride * 540;
	bool varied = false;
	for(int x = 4; x < 1920 * 4; x += 4)
		if(row[x] != row[0] || row[x + 1] != row[1] || row[x + 2] != row[2])
			varied = true;
	CHECK(varied);
	CHECK(row[3] == 255);
	av_frame_unref(decoder->frame);
}

/* Çözücüde bekleyen kareleri boşaltır; çıkan kare sayısı. */
static int flush(cs_decoder *decoder)
{
	int frames = 0;
	avcodec_send_packet(decoder->codec, NULL);
	while(avcodec_receive_frame(decoder->codec, decoder->frame) == 0)
	{
		frames++;
		check_frame(decoder);
	}
	return frames;
}

static void test_reason_is_read_from_log(void)
{
	uint32_t reason = 0;
	CHECK(cs_reason_from_log("Reported Application Reason: 0x80108b02 (Invalid PSN ID)", &reason));
	CHECK(reason == 0x80108b02);
	CHECK(!cs_reason_from_log("Regist waiting for response", &reason));
	CHECK(!cs_reason_from_log(NULL, &reason));
}

/* Mac/iPhone'daki VideoSampleSizeTests ile aynı (GitHub #855). */
static void test_sample_size_guard(void)
{
	CHECK(!cs_sample_size_plausible(0));
	CHECK(!cs_sample_size_plausible((size_t)-1));
	CHECK(!cs_sample_size_plausible((size_t)1 << 63));
	CHECK(!cs_sample_size_plausible(CS_MAX_SAMPLE_BYTES + 1));
	CHECK(cs_sample_size_plausible(1));
	CHECK(cs_sample_size_plausible(2000000));
}

static void test_throttle_thirty_fps_at_four(void)
{
	cs_throttle throttle;
	cs_throttle_init(&throttle, 4);
	int passed = 0;
	uint64_t clock = 0;
	for(int i = 0; i < 30; i++)
	{
		if(cs_throttle_should_pass(&throttle, clock))
			passed++;
		clock += 1000000 / 30;
	}
	CHECK(passed >= 4 && passed <= 5);

	cs_throttle_init(&throttle, 0);
	CHECK(cs_throttle_should_pass(&throttle, 5));
	CHECK(cs_throttle_should_pass(&throttle, 5));
}

static void test_quit_reasons(void)
{
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_STOPPED) == CS_QUIT_STOPPED);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_SESSION_REQUEST_RP_IN_USE) == CS_QUIT_IN_USE);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_SESSION_REQUEST_CONNECTION_REFUSED) == CS_QUIT_REFUSED);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_CTRL_CONNECTION_REFUSED) == CS_QUIT_REFUSED);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_PSN_REGIST_FAILED) == CS_QUIT_PSN_REGIST_FAILED);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_STREAM_CONNECTION_REMOTE_DISCONNECTED) == CS_QUIT_CONSOLE_CLOSED);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_STREAM_CONNECTION_REMOTE_SHUTDOWN) == CS_QUIT_CONSOLE_CLOSED);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_CTRL_CONNECT_FAILED) == CS_QUIT_NETWORK);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_STREAM_CONNECTION_UNKNOWN) == CS_QUIT_NETWORK);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_SESSION_REQUEST_RP_CRASH) == CS_QUIT_RP_CRASHED);
	CHECK(cs_quit_reason(CHIAKI_QUIT_REASON_SESSION_REQUEST_RP_VERSION_MISMATCH) == CS_QUIT_OTHER);
}

static void test_fixture_decodes(const char *path)
{
	size_t size = 0;
	uint8_t *data = read_file(path, &size);
	CHECK(data != NULL);
	if(!data)
		return;
	unit units[64];
	size_t count = access_units(data, size, units, 64);
	CHECK(count == 6);

	cs_decoder decoder;
	CHECK(cs_decoder_init(&decoder) == 0);
	int frames = 0;
	for(size_t i = 0; i < count; i++)
	{
		int got = cs_decoder_decode(&decoder, units[i].data, units[i].size);
		CHECK(got >= 0);
		if(got == 1)
		{
			frames++;
			check_frame(&decoder);
		}
	}
	/* Kare sırası SPS'teki yeniden sıralama derinliği kadar gecikebilir (örnekte 2; PS5'te 0). */
	CHECK(frames >= 4);
	frames += flush(&decoder);
	CHECK(frames == 6);
	cs_decoder_fini(&decoder);

	/* Yeni bir çözücü yalnız ilk anahtar kareyle de 1080p görüntü üretmeli. */
	CHECK(cs_decoder_init(&decoder) == 0);
	CHECK(cs_decoder_decode(&decoder, units[0].data, units[0].size) >= 0);
	CHECK(flush(&decoder) == 1);
	cs_decoder_fini(&decoder);

	for(size_t i = 0; i < count; i++)
		free(units[i].data);
	free(data);
}

static void test_garbage_does_not_crash(void)
{
	cs_decoder decoder;
	CHECK(cs_decoder_init(&decoder) == 0);
	uint8_t garbage[8 + AV_INPUT_BUFFER_PADDING_SIZE] = { 0, 0, 0, 1, 0x65, 0xff, 0x00, 0x12 };
	CHECK(cs_decoder_decode(&decoder, garbage, 8) <= 0);
	CHECK(cs_decoder_decode(&decoder, NULL, 0) == 0);
	cs_decoder_fini(&decoder);
}

/* --- Oturum yaşam döngüsü --- */

typedef struct {
	ChiakiMutex mutex;
	ChiakiCond cond;
	bool quit;
	int reason;
} quit_wait;

static void on_event(int event, int quit_reason, const char *reason_text, void *user)
{
	(void)reason_text;
	quit_wait *wait = user;
	if(event != CS_EVENT_QUIT)
		return;
	chiaki_mutex_lock(&wait->mutex);
	wait->quit = true;
	wait->reason = quit_reason;
	chiaki_mutex_unlock(&wait->mutex);
	chiaki_cond_signal(&wait->cond);
}

static bool quit_pred(void *user)
{
	return ((quit_wait *)user)->quit;
}

/* Bağlanamayan bir adreste oturum kapanmayı bildirmeli; durdurmak hızlı ve güvenli olmalı. */
static void test_session_to_closed_port_quits_and_stops(void)
{
	quit_wait wait = { 0 };
	chiaki_mutex_init(&wait.mutex, false);
	chiaki_cond_init(&wait.cond);
	uint8_t key[16], morning[16], account[8];
	memset(key, 0x31, sizeof(key));
	memset(morning, 1, sizeof(morning));
	memset(account, 1, sizeof(account));
	cs_session *session = cs_session_start("127.0.0.1", key, morning, account, 15, NULL, on_event, NULL, &wait);
	CHECK(session != NULL);
	if(!session)
		return;
	chiaki_mutex_lock(&wait.mutex);
	chiaki_cond_timedwait_pred(&wait.cond, &wait.mutex, 15000, quit_pred, &wait);
	bool quit = wait.quit;
	chiaki_mutex_unlock(&wait.mutex);
	CHECK(quit);
	CHECK(wait.reason != CS_QUIT_STOPPED);

	uint64_t begin = chiaki_time_now_monotonic_ms();
	cs_session_stop(session);
	CHECK(chiaki_time_now_monotonic_ms() - begin < 2000);
	chiaki_cond_fini(&wait.cond);
	chiaki_mutex_fini(&wait.mutex);
}

/* Bağlanmaya çalışırken durdurmak da güvenli olmalı. */
static void test_stop_right_after_start(void)
{
	uint8_t key[16] = { 0 }, morning[16] = { 0 }, account[8] = { 0 };
	cs_session *session = cs_session_start("127.0.0.1", key, morning, account, 15, NULL, NULL, NULL, NULL);
	CHECK(session != NULL);
	cs_session_stop(session);
}

/* 720p istenen oturum da açılır ve hemen durdurulabilir (bağlantı sık koparsa uygulama 720p ister). */
static void test_stop_right_after_start_720p(void)
{
	uint8_t key[16] = { 0 }, morning[16] = { 0 }, account[8] = { 0 };
	cs_session *session = cs_session_start_ex("127.0.0.1", key, morning, account, 15, 720, NULL, NULL, NULL, NULL);
	CHECK(session != NULL);
	cs_session_stop(session);
}

static void count_console(const char *host, const char *name, int awake, void *user)
{
	(void)host;
	(void)name;
	(void)awake;
	(*(int *)user)++;
}

static void test_discover_returns_after_timeout(void)
{
	const char *targets[] = { "127.0.0.1", "not-an-address" };
	int found = 0;
	uint64_t begin = chiaki_time_now_monotonic_ms();
	CHECK(cs_discover(targets, 2, 600, count_console, &found) == 0);
	uint64_t elapsed = chiaki_time_now_monotonic_ms() - begin;
	CHECK(elapsed >= 500 && elapsed < 3000);
	CHECK(found == 0);
	CHECK(cs_discover(NULL, 0, 100, count_console, &found) != 0);
}

static void count_console_ex(const char *host, const char *name, int awake, const char *titleid, const char *app, void *user)
{
	(void)host;
	(void)name;
	(void)awake;
	(void)titleid;
	(void)app;
	(*(int *)user)++;
}

static void count_console_id(const char *host, const char *name, int awake, const char *titleid, const char *app,
		const char *host_id, void *user)
{
	(void)host;
	(void)name;
	(void)awake;
	(void)titleid;
	(void)app;
	(void)host_id;
	(*(int *)user)++;
}

static void test_discover_id_returns_after_timeout(void)
{
	const char *targets[] = { "127.0.0.1" };
	int found = 0;
	CHECK(cs_discover_id(targets, 1, 600, count_console_id, &found) == 0);
	CHECK(found == 0);
	CHECK(cs_discover_id(targets, 1, 100, NULL, &found) != 0);
}

static void test_discover_ex_returns_after_timeout(void)
{
	const char *targets[] = { "127.0.0.1" };
	int found = 0;
	CHECK(cs_discover_ex(targets, 1, 600, count_console_ex, &found) == 0);
	CHECK(found == 0);
	CHECK(cs_discover_ex(targets, 1, 100, NULL, &found) != 0);
}

#ifdef _WIN32
/* couchsubs_native_test --crash <klasör> <tür>: çökme kaydını kurar ve kasıtlı erişim ihlali yapar (CI doğrular). */
static int crash_main(const char *directory, int kind)
{
	wchar_t wide[512];
	if(!MultiByteToWideChar(CP_UTF8, 0, directory, -1, wide, 512))
		return 2;
	/* Windows'un hata penceresi CI'ı bekletmesin. */
	SetErrorMode(SEM_FAILCRITICALERRORS | SEM_NOGPFAULTERRORBOX);
	if(cs_crash_install((const uint16_t *)wide, "Deneme: yerel test\r\n") != 0)
		return 3;
	cs_crash_test(kind);
	return 4; /* buraya gelinmemeli */
}
#endif

/* PS4 oturumu da (H.264, 1080p isteği; düz PS4'te libchiaki 720p'ye indirir) açılır ve hemen durdurulabilir. */
static void test_stop_right_after_start_ps4(void)
{
	uint8_t key[16] = { 0 }, morning[16] = { 0 }, account[8] = { 0 };
	cs_session *session = cs_session_start_console("127.0.0.1", key, morning, account, 15, 1080, 0, NULL, NULL, NULL, NULL);
	CHECK(session != NULL);
	cs_session_stop(session);
}

static void count_console_kind(const char *host, const char *name, int awake, const char *titleid, const char *app,
		const char *host_id, int kind, const char *system_version, void *user)
{
	(void)host;
	(void)name;
	(void)awake;
	(void)titleid;
	(void)app;
	(void)host_id;
	(void)kind;
	(void)system_version;
	(*(int *)user)++;
}

/* PS5 ve PS4 araması (iki kapıya ayrı paket) süre dolunca döner; tür verilmezse ya da geri çağrı yoksa başlamaz. */
static void test_discover_kind_returns_after_timeout(void)
{
	const char *targets[] = { "127.0.0.1" };
	int found = 0;
	CHECK(cs_discover_kind(targets, 1, 600, CS_KIND_PS5 | CS_KIND_PS4, count_console_kind, &found) == 0);
	CHECK(cs_discover_kind(targets, 1, 300, CS_KIND_PS4, count_console_kind, &found) == 0);
	CHECK(found == 0);
	CHECK(cs_discover_kind(targets, 1, 100, 0, count_console_kind, &found) != 0);
	CHECK(cs_discover_kind(targets, 1, 100, CS_KIND_PS4, NULL, &found) != 0);
}

/* --- Kayıt araması: sahte konsol 127.0.0.1:9295 ---
 * Gerçek PS4 olmadan libchiaki'nin kayıt akışını doğrular: arama paketi (PS4 "SRC2", PS5 "SRC3") UDP 9295'e gider,
 * yanıt ("RES2"/"RES3") hem bağlı (broadcast 0) hem bağlanmamış soketle (broadcast 1) alınır, kayıt isteği yanıt
 * veren adrese TCP 9295 ile ve konsol türünün yoluyla (PS4 8.0+ /sie/ps4/rp/sess/rgst) gider. Sahte konsol isteği
 * yanıtsız kapatır; kayıt "yanıt yok" hatasıyla biter. */

typedef struct {
	int target;
	chiaki_socket_t udp;
	chiaki_socket_t tcp;
	char search[16];
	size_t search_size;
	char request[512];
	bool answered;
	bool requested;
} fake_console;

static bool fake_wait_readable(chiaki_socket_t sock, int timeout_ms)
{
	fd_set fds;
	FD_ZERO(&fds);
	FD_SET(sock, &fds);
	struct timeval tv = { timeout_ms / 1000, (timeout_ms % 1000) * 1000 };
	return select((int)sock + 1, &fds, NULL, NULL, &tv) > 0;
}

static void *fake_console_thread(void *user)
{
	fake_console *fake = user;
	if(!fake_wait_readable(fake->udp, 5000))
		return NULL;
	struct sockaddr_in from;
	socklen_t from_size = sizeof(from);
	CHIAKI_SSIZET_TYPE n = recvfrom(fake->udp, (CHIAKI_SOCKET_BUF_TYPE)fake->search, sizeof(fake->search), 0,
			(struct sockaddr *)&from, &from_size);
	if(n <= 0)
		return NULL;
	fake->search_size = (size_t)n;
	const char *res = chiaki_target_is_ps5((ChiakiTarget)fake->target) ? "RES3" : "RES2";
	sendto(fake->udp, (CHIAKI_SOCKET_BUF_TYPE)res, 4, 0, (struct sockaddr *)&from, from_size);
	fake->answered = true;

	if(!fake_wait_readable(fake->tcp, 5000))
		return NULL;
	chiaki_socket_t client = accept(fake->tcp, NULL, NULL);
	if(CHIAKI_SOCKET_IS_INVALID(client))
		return NULL;
	size_t got = 0;
	while(got < sizeof(fake->request) - 1 && fake_wait_readable(client, 2000))
	{
		CHIAKI_SSIZET_TYPE r = recv(client, (CHIAKI_SOCKET_BUF_TYPE)(fake->request + got), (int)(sizeof(fake->request) - 1 - got), 0);
		if(r <= 0)
			break;
		got += (size_t)r;
		if(strstr(fake->request, "\r\n\r\n"))
			break;
	}
	fake->request[got] = '\0';
	fake->requested = true;
	CHIAKI_SOCKET_CLOSE(client);
	return NULL;
}

static bool fake_console_open(fake_console *fake, int target)
{
	memset(fake, 0, sizeof(*fake));
	fake->target = target;
	struct sockaddr_in addr;
	memset(&addr, 0, sizeof(addr));
	addr.sin_family = AF_INET;
	addr.sin_port = htons(REGIST_PORT_TEST);
	addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
	fake->udp = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
	fake->tcp = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
	if(CHIAKI_SOCKET_IS_INVALID(fake->udp) || CHIAKI_SOCKET_IS_INVALID(fake->tcp))
		return false;
	const int reuse = 1;
	setsockopt(fake->tcp, SOL_SOCKET, SO_REUSEADDR, (const CHIAKI_SOCKET_BUF_TYPE)&reuse, sizeof(reuse));
	if(bind(fake->udp, (struct sockaddr *)&addr, sizeof(addr)) < 0)
		return false;
	if(bind(fake->tcp, (struct sockaddr *)&addr, sizeof(addr)) < 0 || listen(fake->tcp, 1) < 0)
		return false;
	return true;
}

static void fake_console_close(fake_console *fake)
{
	if(!CHIAKI_SOCKET_IS_INVALID(fake->udp))
		CHIAKI_SOCKET_CLOSE(fake->udp);
	if(!CHIAKI_SOCKET_IS_INVALID(fake->tcp))
		CHIAKI_SOCKET_CLOSE(fake->tcp);
}

static void print_log(int level, const char *message, void *user)
{
	(void)user;
	fprintf(stderr, "[%d] %s\n", level, message);
}

static void check_regist_flow(int target, int broadcast, const char *search, const char *path)
{
	fake_console fake;
	if(!fake_console_open(&fake, target))
	{
		/* 9295 bu makinede kullanılıyorsa test yapılamaz; sessizce geçmek yerine söylenir. */
		fprintf(stderr, "SKIP regist flow (target %d): 127.0.0.1:%d açılamadı\n", target, REGIST_PORT_TEST);
		fake_console_close(&fake);
		return;
	}
	ChiakiThread thread;
	CHECK(chiaki_thread_create(&thread, fake_console_thread, &fake) == CHIAKI_ERR_SUCCESS);
	uint8_t account[8] = { 1, 2, 3, 4, 5, 6, 7, 8 };
	cs_registered_console out;
	uint32_t reason = 0;
	int result = cs_register_search("127.0.0.1", account, 12345678, target, broadcast, &out, &reason,
			getenv("CS_TEST_VERBOSE") ? print_log : NULL, NULL);
	chiaki_thread_join(&thread, NULL);
	fake_console_close(&fake);

	CHECK(fake.search_size == strlen(search) + 1);
	CHECK(fake.search_size > 0 && memcmp(fake.search, search, strlen(search) + 1) == 0);
	CHECK(fake.answered);
	CHECK(fake.requested);
	char expected[128];
	snprintf(expected, sizeof(expected), "POST %s HTTP/1.1\r\n", path);
	CHECK(strncmp(fake.request, expected, strlen(expected)) == 0);
	CHECK(result == 1);
	CHECK(reason == 0);
}

/* --- Takion: PS5 UDP kapısını kapatınca akış hemen biter (GitHub #1752, CS-A246EU) ---
 * Sahte PS5 127.0.0.1'de Takion el sıkışmasını (INIT → INIT_ACK, COOKIE → COOKIE_ACK) yapar, sonra soketini kapatır.
 * CouchSubs'ın bir sonraki gönderdiği paket ICMP "port unreachable" alır; Takion'un okuma iş parçacığı
 * "Connection refused" (Windows: 10054) ile biter. chiaki-takion-thread-end.patch nedeni takion->recv_error'a yazar
 * ve DISCONNECT olayı bu iş parçacığından gelir: akış bağlantısı bunu görüp oturumu hemen kapatır (eskiden 11-16 sn
 * kapalı sokete "Bad file descriptor" ile kalp atışı gönderip 15 sn'lik görüntü bekçisini bekliyordu). */

typedef struct {
	ChiakiMutex mutex;
	ChiakiCond cond;
	bool connected;
	bool disconnected;
	char why[64];
	ChiakiTakion *takion;
} takion_wait;

static void takion_test_cb(ChiakiTakionEvent *event, void *user)
{
	takion_wait *wait = user;
	chiaki_mutex_lock(&wait->mutex);
	if(event->type == CHIAKI_TAKION_EVENT_TYPE_CONNECTED)
		wait->connected = true;
	else if(event->type == CHIAKI_TAKION_EVENT_TYPE_DISCONNECT)
	{
		wait->disconnected = true;
		/* Olay Takion'un iş parçacığından gelir; neden tam bu anda yazılmış olmalı (akış bağlantısı da böyle okur). */
		snprintf(wait->why, sizeof(wait->why), "%s", wait->takion->recv_error);
	}
	chiaki_cond_signal(&wait->cond);
	chiaki_mutex_unlock(&wait->mutex);
}

static bool takion_connected_pred(void *user) { return ((takion_wait *)user)->connected; }
static bool takion_disconnected_pred(void *user) { return ((takion_wait *)user)->disconnected; }

static void put32(uint8_t *p, uint32_t v) { p[0] = v >> 24; p[1] = v >> 16; p[2] = v >> 8; p[3] = v; }
static void put16(uint8_t *p, uint16_t v) { p[0] = v >> 8; p[1] = v; }

/* Takion denetim iletisi: tür 0, üstbilgi (etiket, gmac, key_pos, parça türü, bayrak, boy = yük + 4), yük. */
static size_t takion_control(uint8_t *out, uint32_t tag, uint8_t chunk, const uint8_t *payload, size_t payload_size)
{
	memset(out, 0, 1 + 0x10);
	out[0] = 0;
	put32(out + 1, tag);
	out[1 + 0xc] = chunk;
	put16(out + 1 + 0xe, (uint16_t)(payload_size + 4));
	if(payload_size)
		memcpy(out + 1 + 0x10, payload, payload_size);
	return 1 + 0x10 + payload_size;
}

static void test_takion_thread_ends_when_console_closes_port(void)
{
	chiaki_socket_t peer = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
	CHECK(!CHIAKI_SOCKET_IS_INVALID(peer));
	if(CHIAKI_SOCKET_IS_INVALID(peer))
		return;
	struct sockaddr_in addr;
	memset(&addr, 0, sizeof(addr));
	addr.sin_family = AF_INET;
	addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
	socklen_t addr_size = sizeof(addr);
	if(bind(peer, (struct sockaddr *)&addr, sizeof(addr)) < 0
		|| getsockname(peer, (struct sockaddr *)&addr, &addr_size) < 0)
	{
		CHECK(!"sahte PS5 soketi açılamadı");
		CHIAKI_SOCKET_CLOSE(peer);
		return;
	}

	ChiakiLog log;
	chiaki_log_init(&log, getenv("CS_TEST_VERBOSE") ? CHIAKI_LOG_ALL : 0, NULL, NULL);
	ChiakiTakion takion;
	memset(&takion, 0, sizeof(takion));
	takion_wait wait = { 0 };
	wait.takion = &takion;
	chiaki_mutex_init(&wait.mutex, false);
	chiaki_cond_init(&wait.cond);

	ChiakiTakionConnectInfo info = { 0 };
	info.log = &log;
	info.sa = (struct sockaddr *)&addr;
	info.sa_len = sizeof(addr);
	info.cb = takion_test_cb;
	info.cb_user = &wait;
	info.protocol_version = 12;
	info.close_socket = true;
	CHECK(chiaki_takion_connect(&takion, &info, NULL) == CHIAKI_ERR_SUCCESS);

	/* INIT ← : yükün ilk 4 baytı CouchSubs'ın etiketi. */
	uint8_t buf[256];
	struct sockaddr_in from;
	socklen_t from_size = sizeof(from);
	CHIAKI_SSIZET_TYPE n = -1;
	if(fake_wait_readable(peer, 5000))
		n = recvfrom(peer, (CHIAKI_SOCKET_BUF_TYPE)buf, sizeof(buf), 0, (struct sockaddr *)&from, &from_size);
	CHECK(n >= 1 + 0x10 + 4);
	if(n >= 1 + 0x10 + 4)
	{
		uint32_t tag_local = ((uint32_t)buf[0x11] << 24) | ((uint32_t)buf[0x12] << 16) | ((uint32_t)buf[0x13] << 8) | buf[0x14];
		/* INIT_ACK → : uzak etiket, a_rwnd, akış sayıları, ilk sıra numarası, 32 baytlık çerez. */
		uint8_t payload[0x10 + 0x20];
		memset(payload, 0x5a, sizeof(payload));
		put32(payload, 0x12345678);
		put32(payload + 4, 0x19000);
		put16(payload + 8, 0x64);
		put16(payload + 0xa, 0x64);
		put32(payload + 0xc, 0x12345678);
		uint8_t out[256];
		size_t size = takion_control(out, tag_local, 2, payload, sizeof(payload));
		sendto(peer, (CHIAKI_SOCKET_BUF_TYPE)out, (int)size, 0, (struct sockaddr *)&from, from_size);
		/* COOKIE ← , COOKIE_ACK → */
		if(fake_wait_readable(peer, 5000))
			recvfrom(peer, (CHIAKI_SOCKET_BUF_TYPE)buf, sizeof(buf), 0, NULL, NULL);
		size = takion_control(out, tag_local, 0xb, NULL, 0);
		sendto(peer, (CHIAKI_SOCKET_BUF_TYPE)out, (int)size, 0, (struct sockaddr *)&from, from_size);
	}

	chiaki_mutex_lock(&wait.mutex);
	chiaki_cond_timedwait_pred(&wait.cond, &wait.mutex, 5000, takion_connected_pred, &wait);
	bool connected = wait.connected;
	chiaki_mutex_unlock(&wait.mutex);
	CHECK(connected);

	/* PS5 akışı kapatır: kapısı kapanır. CouchSubs'ın sonraki paketi (kalp atışı, kumanda) ICMP ile geri döner. */
	CHIAKI_SOCKET_CLOSE(peer);
	uint64_t begin = chiaki_time_now_monotonic_ms();
	bool disconnected = false;
	for(int i = 0; i < 20 && connected && !disconnected; i++)
	{
		const uint8_t ping[4] = { 0 };
		chiaki_takion_send_raw(&takion, ping, sizeof(ping));
		chiaki_mutex_lock(&wait.mutex);
		chiaki_cond_timedwait_pred(&wait.cond, &wait.mutex, 100, takion_disconnected_pred, &wait);
		disconnected = wait.disconnected;
		chiaki_mutex_unlock(&wait.mutex);
	}
	CHECK(disconnected);
	CHECK(chiaki_time_now_monotonic_ms() - begin < 3000);
	CHECK(wait.why[0] != '\0');
#ifndef _WIN32
	CHECK(strcmp(wait.why, strerror(ECONNREFUSED)) == 0);
#endif
	if(getenv("CS_TEST_VERBOSE"))
		fprintf(stderr, "takion closed: %s\n", wait.why);

	chiaki_takion_close(&takion);
	chiaki_cond_fini(&wait.cond);
	chiaki_mutex_fini(&wait.mutex);
}

/* PS4 (8.0+) ve PS5 kaydı chiaki'nin akışını izler; PS4'te aramanın iki yolu (bağlı ve bağlanmamış soket) da yanıtı alır. */
static void test_regist_search_flow(void)
{
	check_regist_flow(CHIAKI_TARGET_PS4_10, 0, "SRC2", "/sie/ps4/rp/sess/rgst");
	check_regist_flow(CHIAKI_TARGET_PS4_10, 1, "SRC2", "/sie/ps4/rp/sess/rgst");
	check_regist_flow(CHIAKI_TARGET_PS4_9, 1, "SRC2", "/sce/rp/regist");
	check_regist_flow(CHIAKI_TARGET_PS5_1, 0, "SRC3", "/sie/ps5/rp/sess/rgst");
}

int main(int argc, char **argv)
{
#ifdef _WIN32
	if(argc == 4 && strcmp(argv[1], "--crash") == 0)
		return crash_main(argv[2], atoi(argv[3]));
#endif
	if(argc < 2)
	{
		fprintf(stderr, "usage: %s <sample-1080p.h264>\n", argv[0]);
		return 2;
	}
	CHECK(cs_init() == 0);
	CHECK(cs_init() == 0);
	test_reason_is_read_from_log();
	test_throttle_thirty_fps_at_four();
	test_sample_size_guard();
	test_quit_reasons();
	test_fixture_decodes(argv[1]);
	test_garbage_does_not_crash();
	test_discover_returns_after_timeout();
	test_discover_ex_returns_after_timeout();
	test_discover_id_returns_after_timeout();
	test_discover_kind_returns_after_timeout();
	test_session_to_closed_port_quits_and_stops();
	test_stop_right_after_start();
	test_stop_right_after_start_720p();
	test_stop_right_after_start_ps4();
	test_regist_search_flow();
	test_takion_thread_ends_when_console_closes_port();
	if(failures)
	{
		fprintf(stderr, "%d check(s) failed\n", failures);
		return 1;
	}
	printf("all native tests passed\n");
	return 0;
}
