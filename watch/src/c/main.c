// Eyes watchapp: starts and stops monitoring on the phone, shows its drowsiness status and
// vibrates for its alerts.
//
// SELECT starts monitoring, a long SELECT stops it, and during an alarm SELECT means "I'm
// awake". While monitoring the phone sends status about once a second, and opens this app
// itself when it needs to alert. Keys and values must match PebbleProtocol.kt on the phone.

#include <pebble.h>

enum {
  STATE_CALIBRATING = 0,
  STATE_AWAKE = 1,
  STATE_EYES_CLOSED = 2,
  STATE_HEAD_DOWN = 3,
  STATE_UNKNOWN = 4,
  STATE_ABSENT = 5,
};

enum {
  LEVEL_NORMAL = 0,
  LEVEL_WARNING = 1,
  LEVEL_ALARM = 2,
};

enum {
  EVENT_WARNING = 1,
  EVENT_STALLED = 3,
  EVENT_TEST = 4,
};

enum {
  PENDING_NONE = 0,
  PENDING_START,
  PENDING_STOP,
};

// Without a status message for this long, the phone is considered gone.
#define STALE_AFTER_MS 5000
// Acknowledgement is sent again while the phone still reports the alarm.
#define ACK_RETRY_MS 3000
#define TICK_MS 1000
#define ALARM_REPEAT_MS 2400
#define LONG_PRESS_MS 800
// "Starting" or "stopping" is shown until the phone confirms, or for at most this long.
#define PENDING_TIMEOUT_MS 5000
// How long a delivery result ("delivered", "failed: ...") stays on screen.
#define NOTE_MS 5000
// An undelivered start or stop is sent again this often while it is pending.
#define RETRY_MS 1000

static Window *s_window;
static TextLayer *s_title_layer;
static TextLayer *s_detail_layer;
static TextLayer *s_hint_layer;
static GFont s_font_alarm;
static GFont s_font_title;
static GFont s_font_body;
static AppTimer *s_alarm_timer;
static AppTimer *s_tick_timer;

static bool s_have_data;
static bool s_ready;
static bool s_running;
static bool s_stalled;
static bool s_connected = true;
static bool s_acknowledged;
static int s_state;
static int s_level;
static int s_closed_ds;
static int s_drowsy_ds;
static int64_t s_last_message_ms;
static int64_t s_ack_sent_ms;
static int s_pending;
static int64_t s_pending_ms;
static uint32_t s_pending_key;
static bool s_pending_delivered;
static int64_t s_pending_sent_ms;
static bool s_outbox_busy;
static const char *s_note;
static int64_t s_note_ms;
static char s_detail_text[64];

static const uint32_t ALARM_PATTERN[] = {900, 300, 900, 300};
static const uint32_t WARNING_PATTERN[] = {300, 200, 300, 200, 300};

static int64_t now_ms(void) {
  time_t seconds;
  uint16_t millis;
  time_ms(&seconds, &millis);
  return (int64_t)seconds * 1000 + millis;
}

static int32_t tuple_int(const Tuple *t) {
  if (t->type == TUPLE_INT) {
    if (t->length == 1) return t->value->int8;
    if (t->length == 2) return t->value->int16;
    return t->value->int32;
  }
  if (t->type == TUPLE_UINT) {
    if (t->length == 1) return t->value->uint8;
    if (t->length == 2) return t->value->uint16;
    return (int32_t)t->value->uint32;
  }
  return 0;
}

// Deciseconds shown on screen: 0 to 999.9 s.
static int clamp_ds(int32_t value) {
  if (value < 0) return 0;
  if (value > 9999) return 9999;
  return (int)value;
}

static void set_note(const char *note) {
  s_note = note;
  s_note_ms = now_ms();
}

static const char *note_text(void) {
  return (s_note && now_ms() - s_note_ms < NOTE_MS) ? s_note : "";
}

static const char *failure_text(AppMessageResult result) {
  switch (result) {
    case APP_MSG_SEND_TIMEOUT: return "发送失败：\n手机没回应";
    case APP_MSG_SEND_REJECTED: return "发送失败：\n手机拒收";
    case APP_MSG_NOT_CONNECTED: return "发送失败：\n未连接";
    case APP_MSG_BUSY: return "发送失败：忙";
    default: return "发送失败";
  }
}

static AppMessageResult send_flag(uint32_t key) {
  DictionaryIterator *out;
  AppMessageResult result = app_message_outbox_begin(&out);
  if (result != APP_MSG_OK) return result;
  dict_write_uint8(out, key, 1);
  result = app_message_outbox_send();
  if (result == APP_MSG_OK) s_outbox_busy = true;
  return result;
}

// ---- Vibration ----

static bool alarm_active(void) {
  return s_have_data && s_running && s_level == LEVEL_ALARM && !s_acknowledged;
}

static void alarm_vibe(void *context) {
  VibePattern pattern = {.durations = ALARM_PATTERN, .num_segments = ARRAY_LENGTH(ALARM_PATTERN)};
  vibes_enqueue_custom_pattern(pattern);
  s_alarm_timer = app_timer_register(ALARM_REPEAT_MS, alarm_vibe, NULL);
}

static void start_alarm(void) {
  if (s_alarm_timer) return;
  light_enable(true);
  alarm_vibe(NULL);
}

static void stop_alarm(void) {
  if (!s_alarm_timer) return;
  app_timer_cancel(s_alarm_timer);
  s_alarm_timer = NULL;
  vibes_cancel();
  light_enable(false);
}

static void sync_alarm(void) {
  if (alarm_active()) {
    start_alarm();
  } else {
    stop_alarm();
  }
}

static void vibe_warning(void) {
  VibePattern pattern = {.durations = WARNING_PATTERN, .num_segments = ARRAY_LENGTH(WARNING_PATTERN)};
  vibes_enqueue_custom_pattern(pattern);
}

static void on_event(int event) {
  if (alarm_active()) return;  // The alarm is already vibrating.
  switch (event) {
    case EVENT_WARNING:
    case EVENT_TEST:
      vibe_warning();
      break;
    case EVENT_STALLED:
      vibes_long_pulse();
      break;
    default:
      break;
  }
}

// ---- Display ----

static const char *state_text(int state) {
  switch (state) {
    case STATE_CALIBRATING: return "校准中";
    case STATE_AWAKE: return "清醒";
    case STATE_EYES_CLOSED: return "闭眼";
    case STATE_HEAD_DOWN: return "低头";
    case STATE_UNKNOWN: return "无法判断";
    case STATE_ABSENT: return "未检测到人";
    default: return "";
  }
}

static GColor state_color(int state) {
#ifdef PBL_COLOR
  switch (state) {
    case STATE_CALIBRATING: return GColorCobaltBlue;
    case STATE_AWAKE: return GColorIslamicGreen;
    case STATE_EYES_CLOSED:
    case STATE_HEAD_DOWN: return GColorOrange;
    default: return GColorDarkGray;
  }
#else
  return GColorWhite;
#endif
}

static void set_colors(GColor background, GColor text) {
  window_set_background_color(s_window, background);
  text_layer_set_text_color(s_title_layer, text);
  text_layer_set_text_color(s_detail_layer, text);
  text_layer_set_text_color(s_hint_layer, text);
}

static void update_ui(void) {
  const char *title;
  const char *hint = "";
  GColor background = PBL_IF_COLOR_ELSE(GColorDarkGray, GColorWhite);
  GColor text = PBL_IF_COLOR_ELSE(GColorWhite, GColorBlack);
  GFont title_font = s_font_title;
  s_detail_text[0] = '\0';

  if (!s_connected) {
    title = "手机断开";
  } else if (!s_have_data) {
    title = "等待手机";
  } else if (alarm_active()) {
    title = "醒醒！";
    title_font = s_font_alarm;
    strncpy(s_detail_text, "睁眼即停止\n或按中键", sizeof(s_detail_text) - 1);
    background = PBL_IF_COLOR_ELSE(GColorRed, GColorBlack);
    text = GColorWhite;
  } else if (s_pending == PENDING_START) {
    title = "正在开始";
    strncpy(s_detail_text, note_text(), sizeof(s_detail_text) - 1);
  } else if (s_pending == PENDING_STOP) {
    title = "正在停止";
    strncpy(s_detail_text, note_text(), sizeof(s_detail_text) - 1);
  } else if (!s_running && s_ready) {
    title = "待命";
    strncpy(s_detail_text, note_text(), sizeof(s_detail_text) - 1);
    hint = "按中键开始";
  } else if (!s_running) {
    title = "手机未就绪";
    strncpy(s_detail_text, "请打开手机上的\nEyes", sizeof(s_detail_text) - 1);
    hint = "按中键开始";
  } else if (now_ms() - s_last_message_ms > STALE_AFTER_MS) {
    title = "等待手机";
  } else {
    title = s_stalled ? "检测中断" : state_text(s_state);
    snprintf(s_detail_text, sizeof(s_detail_text), "闭眼 %d.%d 秒\n合计 %d.%d 秒",
             s_closed_ds / 10, s_closed_ds % 10, s_drowsy_ds / 10, s_drowsy_ds % 10);
    if (s_level == LEVEL_ALARM) {
      hint = "已确认";
    } else if (s_level == LEVEL_WARNING) {
      hint = "已提醒";
    } else {
      hint = "长按中键停止";
    }
    if (!s_stalled) background = state_color(s_state);
  }

  set_colors(background, text);
  text_layer_set_font(s_title_layer, title_font);
  text_layer_set_text(s_title_layer, title);
  text_layer_set_text(s_detail_layer, s_detail_text);
  text_layer_set_text(s_hint_layer, hint);
}

// ---- Messages ----

static void inbox_received(DictionaryIterator *iter, void *context) {
  Tuple *t;
  if ((t = dict_find(iter, MESSAGE_KEY_READY))) s_ready = tuple_int(t) != 0;
  if ((t = dict_find(iter, MESSAGE_KEY_RUNNING))) s_running = tuple_int(t) != 0;
  if ((t = dict_find(iter, MESSAGE_KEY_STATE))) s_state = tuple_int(t);
  if ((t = dict_find(iter, MESSAGE_KEY_LEVEL))) s_level = tuple_int(t);
  if ((t = dict_find(iter, MESSAGE_KEY_CLOSED_DS))) s_closed_ds = clamp_ds(tuple_int(t));
  if ((t = dict_find(iter, MESSAGE_KEY_DROWSY_DS))) s_drowsy_ds = clamp_ds(tuple_int(t));
  if ((t = dict_find(iter, MESSAGE_KEY_STALLED))) s_stalled = tuple_int(t) != 0;
  s_have_data = true;
  s_last_message_ms = now_ms();
  if (!s_running || s_level != LEVEL_ALARM) s_acknowledged = false;
  // The phone answered: done, or (not in standby) it showed a notification instead.
  if ((s_pending == PENDING_START && (s_running || !s_ready)) ||
      (s_pending == PENDING_STOP && !s_running)) {
    s_pending = PENDING_NONE;
  }

  sync_alarm();
  if ((t = dict_find(iter, MESSAGE_KEY_EVENT))) on_event(tuple_int(t));
  update_ui();
}

static void acknowledge(void) {
  s_acknowledged = true;
  s_ack_sent_ms = now_ms();
  stop_alarm();
  send_flag(MESSAGE_KEY_ACK);
}

static void send_pending(void) {
  s_pending_sent_ms = now_ms();
  AppMessageResult result = send_flag(s_pending_key);
  if (result != APP_MSG_OK) set_note(failure_text(result));
}

// Start and stop are sent until the phone's Pebble app confirms delivery, then shown as
// pending until the phone's status says it is done.
static void request(int pending, uint32_t key) {
  s_pending = pending;
  s_pending_ms = now_ms();
  s_pending_key = key;
  s_pending_delivered = false;
  s_note = NULL;
  if (!s_outbox_busy) send_pending();
}

static void request_start(void) {
  request(PENDING_START, MESSAGE_KEY_START);
}

static void outbox_sent(DictionaryIterator *iter, void *context) {
  s_outbox_busy = false;
  if (s_pending && dict_find(iter, s_pending_key)) {
    s_pending_delivered = true;
    set_note("已送达手机");
    update_ui();
  }
}

static void outbox_failed(DictionaryIterator *iter, AppMessageResult reason, void *context) {
  s_outbox_busy = false;
  if (s_pending && dict_find(iter, s_pending_key)) {
    set_note(failure_text(reason));
    update_ui();
  }
}

static void select_clicked(ClickRecognizerRef recognizer, void *context) {
  if (alarm_active()) {
    acknowledge();
  } else if (s_connected && s_have_data && !s_running) {
    request_start();
  } else {
    send_flag(MESSAGE_KEY_HELLO);
  }
  update_ui();
}

// Stopping takes a long press, so it does not happen by accident. During an alarm a long
// press only acknowledges it.
static void select_long_pressed(ClickRecognizerRef recognizer, void *context) {
  if (alarm_active()) {
    acknowledge();
  } else if (s_connected && s_running) {
    vibes_short_pulse();
    request(PENDING_STOP, MESSAGE_KEY_STOP);
  } else if (s_connected && s_have_data) {
    request_start();
  }
  update_ui();
}

static void click_config(void *context) {
  window_single_click_subscribe(BUTTON_ID_SELECT, select_clicked);
  window_long_click_subscribe(BUTTON_ID_SELECT, LONG_PRESS_MS, select_long_pressed, NULL);
}

static void on_connection(bool connected) {
  s_connected = connected;
  if (!connected) {
    if (s_running) vibes_long_pulse();
  } else {
    send_flag(MESSAGE_KEY_HELLO);
  }
  update_ui();
}

static void tick(void *context) {
  s_tick_timer = app_timer_register(TICK_MS, tick, NULL);
  if (!s_have_data && s_connected) send_flag(MESSAGE_KEY_HELLO);
  if (s_pending && now_ms() - s_pending_ms > PENDING_TIMEOUT_MS) {
    s_pending = PENDING_NONE;
    if (s_pending_delivered) {
      set_note("手机收到了，\n但没有执行");
    } else if (!s_note) {
      set_note("发送失败：\n手机没回应");
    }
  } else if (s_pending && !s_pending_delivered && !s_outbox_busy &&
             now_ms() - s_pending_sent_ms >= RETRY_MS) {
    send_pending();
  }
  if (s_acknowledged && s_level == LEVEL_ALARM && now_ms() - s_ack_sent_ms > ACK_RETRY_MS) {
    s_ack_sent_ms = now_ms();
    send_flag(MESSAGE_KEY_ACK);
  }
  update_ui();
}

// ---- Window ----

static TextLayer *make_text_layer(Layer *root, GRect frame, GFont font) {
  TextLayer *layer = text_layer_create(frame);
  text_layer_set_background_color(layer, GColorClear);
  text_layer_set_text_alignment(layer, GTextAlignmentCenter);
  text_layer_set_overflow_mode(layer, GTextOverflowModeWordWrap);
  text_layer_set_font(layer, font);
  layer_add_child(root, text_layer_get_layer(layer));
  return layer;
}

static void window_load(Window *window) {
  Layer *root = window_get_root_layer(window);
  GRect bounds = layer_get_bounds(root);
  int inset = PBL_IF_ROUND_ELSE(bounds.size.w / 8, 4);
  int width = bounds.size.w - 2 * inset;
  int title_y = bounds.size.h * 15 / 100;

  s_title_layer = make_text_layer(root, GRect(inset, title_y, width, 48), s_font_title);
  s_detail_layer = make_text_layer(root, GRect(inset, title_y + 48, width, 52), s_font_body);
  s_hint_layer = make_text_layer(root, GRect(inset, bounds.size.h - PBL_IF_ROUND_ELSE(56, 36), width, 28),
                                 s_font_body);
  update_ui();
}

static void window_unload(Window *window) {
  text_layer_destroy(s_title_layer);
  text_layer_destroy(s_detail_layer);
  text_layer_destroy(s_hint_layer);
}

static void init(void) {
  s_font_alarm = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_FONT_CJK_36));
  s_font_title = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_FONT_CJK_24));
  s_font_body = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_FONT_CJK_18));

  s_window = window_create();
  window_set_click_config_provider(s_window, click_config);
  window_set_window_handlers(s_window, (WindowHandlers){
    .load = window_load,
    .unload = window_unload,
  });
  window_stack_push(s_window, true);

  s_connected = connection_service_peek_pebble_app_connection();
  connection_service_subscribe((ConnectionHandlers){
    .pebble_app_connection_handler = on_connection,
  });

  app_message_register_inbox_received(inbox_received);
  app_message_register_outbox_sent(outbox_sent);
  app_message_register_outbox_failed(outbox_failed);
  app_message_open(256, 64);
  send_flag(MESSAGE_KEY_HELLO);
  s_tick_timer = app_timer_register(TICK_MS, tick, NULL);
}

static void deinit(void) {
  stop_alarm();
  if (s_tick_timer) app_timer_cancel(s_tick_timer);
  connection_service_unsubscribe();
  app_message_deregister_callbacks();
  window_destroy(s_window);
  fonts_unload_custom_font(s_font_alarm);
  fonts_unload_custom_font(s_font_title);
  fonts_unload_custom_font(s_font_body);
}

int main(void) {
  init();
  app_event_loop();
  deinit();
}
