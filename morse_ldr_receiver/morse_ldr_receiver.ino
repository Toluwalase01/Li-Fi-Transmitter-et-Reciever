/*
 * ============================================================
 *  Morse LDR Receiver — Arduino Uno
 *  For bb's Li-Fi flashlight-to-Arduino project
 * ============================================================
 *  WIRING:
 *   LDR module (with comparator/AO pin):
 *     AO (analog out)  → A0
 *     VCC              → 5V
 *     GND              → GND
 *   (Optional: digital DO pin of module not used here — we read
 *    raw analog voltage for better sensitivity control)
 *
 *   I2C LCD 16x2 (PCF8574 backpack):
 *     SDA → A4
 *     SCL → A5
 *     VCC → 5V
 *     GND → GND
 *   Default I2C address: 0x27  (change below if needed)
 *
 *  LIBRARIES NEEDED (install via Arduino IDE > Library Manager):
 *   • LiquidCrystal_I2C  (by Frank de Bruijn / johnrickman)
 *
 *  HOW IT WORKS:
 *   1. Reads LDR analog value every ~1ms
 *   2. Classifies signal as ON (bright = torch) or OFF (dark)
 *   3. Measures duration of each ON and OFF pulse
 *   4. Decodes to Morse (dot/dash based on ON duration)
 *   5. Uses OFF duration to detect letter/word boundaries
 *   6. Looks up decoded Morse in table → ASCII character
 *   7. Displays on LCD; scrolls if needed
 *
 *  CALIBRATION:
 *   - LIGHT_THRESHOLD: analog value (0-1023) above which = flash ON
 *     Set this between your ambient light reading and torch reading.
 *     Open Serial Monitor at 9600 baud to see live sensor values.
 *   - UNIT_MS: dot duration in ms. Must match the app's "Dot (ms)" slider.
 *     Default 100ms. Increase to 150–200ms if missing symbols.
 * ============================================================
 */

#include <Wire.h>
#include <LiquidCrystal_I2C.h>

// ── Configuration ────────────────────────────────────────────
#define LDR_PIN         A0        // Analog LDR input
#define LIGHT_THRESHOLD 100       // Tune this! (0–1023). Bright=flash=ON
#define UNIT_MS         100      // Dot duration ms — MUST match app slider
#define LED_PIN         13       // LED flashes when light is detected
#define BUZZER_PIN      12       // Buzzer sounds on flash and completion
#define BUZZER_FREQ     1000     // Tone frequency for incoming Morse signal

// Custom LCD characters
byte SMILEY_CHAR[8] = {
  0b00000,
  0b01010,
  0b01010,
  0b00000,
  0b10001,
  0b01110,
  0b00000,
  0b00000
};

// Derived timing windows (±40% tolerance)
#define DOT_MAX_MS      (UNIT_MS * 2)        // threshold between dot and dash (~2 units)
#define DASH_MIN_MS     (UNIT_MS * 2)        // 2 units and above = dash
#define LETTER_GAP_MS   (UNIT_MS * 3)        // 3 units OFF = end of letter
#define WORD_GAP_MS     (UNIT_MS * 7)        // 7 units OFF = word space
#define RESET_GAP_MS    (UNIT_MS * 40)       // 40 units OFF = message done (more tolerant for slow transmit)

// LCD
#define LCD_ADDR        0x27      // Try 0x3F if display blank
#define LCD_COLS        16
#define LCD_ROWS        2

// ── Globals ──────────────────────────────────────────────────
LiquidCrystal_I2C lcd(LCD_ADDR, LCD_COLS, LCD_ROWS);

char morseBuffer[8];              // Accumulates dots/dashes for one letter
int  morseIdx = 0;

char line1[17] = "";              // LCD row 1 text
char line2[17] = "";              // LCD row 2 text
int  cursorPos = 0;               // Current position across both lines
bool newMessage = true;

unsigned long lastChangeTime = 0;
bool lastState = false;           // false=OFF, true=ON
bool currentState = false;
unsigned long onStart = 0;
unsigned long offStart = 0;
bool inLetter = false;
bool messageComplete = false;
unsigned long messageDoneTime = 0;
unsigned long lastScrollTime = 0;
int scrollIndex = 0;
const unsigned long AUTO_RESET_MS = 5000;  // Reset receiver display after 10 sec idle
const unsigned long SCROLL_INTERVAL_MS = 200; // Scroll interval for the ready prompt
const char READY_SCROLL_TEXT[] = "      #BringBackOurChildren      ";

// Debug serial output (disable to save RAM if needed)
#define DEBUG_SERIAL true

// ── Morse lookup table ────────────────────────────────────────
struct MorseEntry {
  const char* code;
  char        ch;
};

const MorseEntry MORSE_TABLE[] = {
  {".-",   'A'}, {"-...", 'B'}, {"-.-.", 'C'}, {"-..",  'D'},
  {".",    'E'}, {"..-.", 'F'}, {"--.",  'G'}, {"....", 'H'},
  {"..",   'I'}, {".---", 'J'}, {"-.-",  'K'}, {".-..", 'L'},
  {"--",   'M'}, {"-.",   'N'}, {"---",  'O'}, {".--.", 'P'},
  {"--.-", 'Q'}, {".-.",  'R'}, {"...",  'S'}, {"-",    'T'},
  {"..-",  'U'}, {"...-", 'V'}, {".--",  'W'}, {"-..-", 'X'},
  {"-.--", 'Y'}, {"--..", 'Z'},
  {"-----",'0'}, {".----",'1'}, {"..---",'2'}, {"...--",'3'},
  {"....-",'4'}, {".....", '5'}, {"-....", '6'}, {"--...", '7'},
  {"---..", '8'}, {"----.", '9'},
  {NULL, 0}
};

char decodeMorse(const char* code) {
  for (int i = 0; MORSE_TABLE[i].code != NULL; i++) {
    if (strcmp(code, MORSE_TABLE[i].code) == 0) {
      return MORSE_TABLE[i].ch;
    }
  }
  return '?';
}

// ── LCD helpers ───────────────────────────────────────────────
void lcdPrint(char c) {
  if (newMessage) {
    // Clear and start fresh
    memset(line1, ' ', 16); line1[16] = 0;
    memset(line2, ' ', 16); line2[16] = 0;
    cursorPos = 0;
    newMessage = false;
  }

  if (cursorPos >= 32) {
    // Scroll: shift line2 → line1, clear line2
    strncpy(line1, line2, 16); line1[16] = 0;
    memset(line2, ' ', 16); line2[16] = 0;
    cursorPos = 16;
  }

  if (cursorPos < 16) {
    line1[cursorPos] = c;
  } else {
    line2[cursorPos - 16] = c;
  }
  cursorPos++;

  lcd.setCursor(0, 0);
  lcd.print(line1);
  lcd.setCursor(0, 1);
  lcd.print(line2);
}

void lcdShowStatus(const char* top, const char* bottom) {
  lcd.setCursor(0, 0); lcd.print(top);
  for (int i = strlen(top); i < 16; i++) lcd.print(' ');
  lcd.setCursor(0, 1); lcd.print(bottom);
  for (int i = strlen(bottom); i < 16; i++) lcd.print(' ');
}

void startSignalFeedback() {
  digitalWrite(LED_PIN, HIGH);
}

void stopSignalFeedback() {
  digitalWrite(LED_PIN, LOW);
}

void playCompletionTone() {
  tone(BUZZER_PIN, 880);
  delay(80);
  tone(BUZZER_PIN, 1320);
  delay(80);
  tone(BUZZER_PIN, 1760);
  delay(80);
  noTone(BUZZER_PIN);
}

void playReadyTone() {
  tone(BUZZER_PIN, 1200);
  delay(60);
  noTone(BUZZER_PIN);
}

void playHappyTone() {
  // Cheerful rising melody
  tone(BUZZER_PIN, 1047); delay(100);  // C
  tone(BUZZER_PIN, 1175); delay(100);  // D
  tone(BUZZER_PIN, 1319); delay(100);  // E
  tone(BUZZER_PIN, 1568); delay(150);  // G (longer)
  noTone(BUZZER_PIN);
}

// ── Signal processing ─────────────────────────────────────────
void handleSymbolEnd(unsigned long duration) {
  // Flash ON ended — classify as dot or dash
  if (morseIdx >= 6) return;  // buffer full, skip

  if (duration < 30) return;  // noise filter

  if (duration <= DOT_MAX_MS) {
    morseBuffer[morseIdx++] = '.';
    if (DEBUG_SERIAL) Serial.print('.');
  } else {
    morseBuffer[morseIdx++] = '-';
    if (DEBUG_SERIAL) Serial.print('-');
  }
  morseBuffer[morseIdx] = '\0';
  inLetter = true;
}

void handleLetterEnd() {
  if (!inLetter || morseIdx == 0) return;
  char decoded = decodeMorse(morseBuffer);
  if (DEBUG_SERIAL) {
    Serial.print(" ["); Serial.print(morseBuffer); Serial.print("]→"); Serial.println(decoded);
  }
  lcdPrint(decoded);
  morseIdx = 0;
  morseBuffer[0] = '\0';
  inLetter = false;
}

void handleWordEnd() {
  handleLetterEnd();
  lcdPrint(' ');
  if (DEBUG_SERIAL) Serial.println(" [SPACE]");
}

void showReadyPrompt() {
  scrollIndex = 0;
  lastScrollTime = millis();
  lcdShowStatus("                ", "INPUT MESSAGE");
  lcd.setCursor(14, 1);
  lcd.write(byte(0));
}

void resetReceiver() {
  messageComplete = false;
  newMessage = true;
  morseIdx = 0;
  morseBuffer[0] = '\0';
  inLetter = false;
  showReadyPrompt();
  playHappyTone();
  if (DEBUG_SERIAL) Serial.println("--- Ready for next ---");
}

void handleMessageEnd() {
  handleLetterEnd();
  newMessage = true;
  messageComplete = true;
  messageDoneTime = millis();
  if (DEBUG_SERIAL) Serial.println("\n--- Message done ---");
  lcdShowStatus("  -- Message --  ", "    complete   ");
  playCompletionTone();
}

// ── Setup ─────────────────────────────────────────────────────
void setup() {
  Serial.begin(9600);

  lcd.init();
  lcd.backlight();
  lcd.createChar(0, SMILEY_CHAR);
  lcdShowStatus("  LDR Receiver  ", " Calibrating... ");
  delay(1000);

  // Auto-calibrate: read ambient light level
  int ambient = analogRead(LDR_PIN);
  Serial.print("Ambient LDR: "); Serial.println(ambient);
  Serial.print("Threshold set: "); Serial.println(LIGHT_THRESHOLD);
  Serial.println("Point flashlight at LDR and transmit.");

  pinMode(LED_PIN, OUTPUT);
  pinMode(BUZZER_PIN, OUTPUT);
  digitalWrite(LED_PIN, LOW);
  noTone(BUZZER_PIN);

  showReadyPrompt();
  playReadyTone();

  lastState = (analogRead(LDR_PIN) > LIGHT_THRESHOLD);
  lastChangeTime = millis();
}

// ── Main loop ─────────────────────────────────────────────────
void updateReadyScroll(unsigned long now) {
  if (!newMessage || messageComplete) return;
  if (now - lastScrollTime < SCROLL_INTERVAL_MS) return;

  lastScrollTime = now;
  int len = strlen(READY_SCROLL_TEXT);
  char window[17];
  for (int i = 0; i < 16; i++) {
    window[i] = READY_SCROLL_TEXT[(scrollIndex + i) % len];
  }
  window[16] = '\0';
  lcd.setCursor(0, 0);
  lcd.print(window);
  scrollIndex = (scrollIndex + 1) % len;
}

void loop() {
  int raw = analogRead(LDR_PIN);
  currentState = (raw < LIGHT_THRESHOLD);
  unsigned long now = millis();

  updateReadyScroll(now);

  // Optionally print live sensor for calibration:
  // Serial.println(raw);  // uncomment to tune LIGHT_THRESHOLD

  if (currentState != lastState) {
    unsigned long duration = now - lastChangeTime;
    lastChangeTime = now;

    if (!currentState) {
      // Transition: ON → OFF (flash ended)
      stopSignalFeedback();
      handleSymbolEnd(duration);
      offStart = now;
    } else {
      // Transition: OFF → ON (gap ended, new flash started)
      startSignalFeedback();
      unsigned long offDuration = now - offStart;

      if (offDuration >= WORD_GAP_MS) {
        handleWordEnd();
      } else if (offDuration >= LETTER_GAP_MS) {
        handleLetterEnd();
      }
      // else: inter-symbol gap within same letter — do nothing
    }

    lastState = currentState;
  }

  // Timeout detection while signal is OFF
  if (!currentState) {
    unsigned long offDuration = now - lastChangeTime;

    if (offDuration >= RESET_GAP_MS && !newMessage) {
      handleMessageEnd();
    } else if (offDuration >= WORD_GAP_MS && inLetter) {
      handleWordEnd();
    } else if (offDuration >= LETTER_GAP_MS && inLetter) {
      handleLetterEnd();
    }
  }

  if (messageComplete && (now - messageDoneTime >= AUTO_RESET_MS)) {
    resetReceiver();
  }

  delay(1);  // ~1ms polling = plenty for 100ms dots
}
