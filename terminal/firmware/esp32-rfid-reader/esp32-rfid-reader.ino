// RFID-Leser für das JavaFX-Terminal (Issue #29).
//
// Der ESP32 sendet jeden erkannten Scan als UTF-8-JSON-Zeile über USB-Serial
// an JavaFX.
//
//     {"rfidUid":"04A3B2C1","terminalNumber":23102003}
//
// JavaFX übernimmt die Zeitstempel und die gesicherte Verbindung zum Server.
// Der ESP32 nutzt weder WLAN noch NTP oder TLS. Über USB gibt es keine
// Empfangsbestätigung und der ESP32 puffert keine Scans. Ein Scan kann
// verloren gehen, wenn JavaFX gerade nicht liest.
//
// Startmeldungen beginnen mit "#" und JavaFX verwirft sie.
//
// Verkabelung RC522 an ESP32 (Tabelle in terminal/README.md):
//     SDA/SS -> GPIO 5     SCK  -> GPIO 18
//     MOSI   -> GPIO 23    MISO -> GPIO 19
//     3V3 und GND entsprechend verbinden. Reset per SPI, RST bleibt frei.
//
// Benötigte Bibliothek: MFRC522 von GithubCommunity

#include <SPI.h>
#include <MFRC522.h>
#include <string.h>

// Die Terminalnummer vor dem Flashen für das jeweilige Gerät eintragen.
constexpr int TERMINAL_NUMBER = 23102003;

constexpr uint8_t PIN_SS = 5;
constexpr unsigned long BAUD = 115200;

constexpr unsigned long POLL_INTERVAL_MS = 50;
constexpr uint8_t CARD_REMOVAL_TIMEOUTS = 3;
constexpr size_t UID_HEX_BUFFER_SIZE = 2 * sizeof(MFRC522::Uid::uidByte) + 1;

MFRC522 reader(PIN_SS, MFRC522::UNUSED_PIN);

char lastReportedUid[UID_HEX_BUFFER_SIZE] = {};
uint8_t consecutiveTimeouts = 0;

void setup() {
  Serial.begin(BAUD);
  while (!Serial) {
    delay(10);
  }

  SPI.begin();
  reader.PCD_Init();

  // Das Versionsregister dient zur Verbindungskontrolle. 0x00 und 0xFF
  // deuten auf eine fehlende Antwort des Lesers hin.
  const byte version = reader.PCD_ReadRegister(MFRC522::VersionReg);
  Serial.printf("# RC522 VersionReg 0x%02X\r\n", static_cast<unsigned int>(version));

  if (version == 0x00 || version == 0xFF) {
    Serial.println("# RFID-Leser antwortet nicht, Verkabelung pruefen");
  } else {
    Serial.println("# RFID-Leser bereit");
  }
}

// Pro UID-Byte zwei Hexzeichen in Großschreibung ausgeben, auch bei führender Null.
void formatUid(const MFRC522::Uid& uid, char* hex) {
  constexpr char HEX_DIGITS[] = "0123456789ABCDEF";
  for (byte i = 0; i < uid.size; i++) {
    const byte value = uid.uidByte[i];
    hex[2 * i] = HEX_DIGITS[value >> 4];
    hex[2 * i + 1] = HEX_DIGITS[value & 0x0F];
  }
  hex[2 * uid.size] = '\0';
}

void loop() {
  delay(POLL_INTERVAL_MS);

  // WUPA weckt auch Karten, die nach dem letzten Lesen im HALT-Zustand sind.
  byte atqa[2];
  byte atqaSize = sizeof(atqa);
  const auto status = reader.PICC_WakeupA(atqa, &atqaSize);
  if (status == MFRC522::STATUS_TIMEOUT) {
    // Erst drei Timeouts in Folge gelten als Entfernen der Karte. Danach
    // löst dieselbe UID beim nächsten erfolgreichen Lesen wieder einen Scan aus.
    if (lastReportedUid[0] != '\0' && ++consecutiveTimeouts >= CARD_REMOVAL_TIMEOUTS) {
      lastReportedUid[0] = '\0';
    }
    return;
  }
  consecutiveTimeouts = 0;
  // Bei einer Kollision kann der Leser noch eine Karte auswählen.
  if ((status != MFRC522::STATUS_OK && status != MFRC522::STATUS_COLLISION)
      || !reader.PICC_ReadCardSerial()) {
    return;
  }

  char uidHex[UID_HEX_BUFFER_SIZE];
  formatUid(reader.uid, uidHex);

  if (strcmp(uidHex, lastReportedUid) != 0) {
    // Hexzeichen lassen sich direkt als JSON-String ausgeben.
    Serial.printf("{\"rfidUid\":\"%s\",\"terminalNumber\":%d}\r\n", uidHex, TERMINAL_NUMBER);
    strcpy(lastReportedUid, uidHex);
  }

  // Auch eine bereits gemeldete Karte nach dem Lesen in HALT versetzen
  // und den Crypto1-Modus des Lesers beenden.
  reader.PICC_HaltA();
  reader.PCD_StopCrypto1();
}
