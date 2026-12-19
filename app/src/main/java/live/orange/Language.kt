package live.orange

import java.util.Locale
import androidx.compose.runtime.staticCompositionLocalOf

// Column order follows the catalog below. Both writing systems share the Chinese-speaking map.
data class Language(val tag:String,val name:String,val lat:Float,val lon:Float,val column:Int,val mask:Int) {
    fun text(key:String) = translations[key]?.get(column) ?: key
}
val languages=listOf(
    Language("en-US","English",38.9f,-77.0f,0,2),
    Language("zh-CN","简体中文",39.9f,116.4f,1,1),
    Language("zh-TW","繁體中文",25.0f,121.6f,2,1),
    Language("ja-JP","日本語",35.7f,139.7f,3,4),
    Language("ko-KR","한국어",37.6f,127f,4,8),
    Language("es-ES","Español",40.4f,-3.7f,5,16),
    Language("fr-FR","Français",48.9f,2.35f,6,32),
    Language("de-DE","Deutsch",52.5f,13.4f,7,64),
    Language("pt-BR","Português",-15.8f,-47.9f,8,128),
    Language("it-IT","Italiano",41.9f,12.5f,9,256),
    Language("ru-RU","Русский",55.8f,37.6f,10,512)
)
fun systemLanguage(locale:Locale):Language {
    if(locale.language=="zh" && (locale.script=="Hant" || locale.country in setOf("TW","HK","MO"))) return languages[2]
    return languages.firstOrNull { it.tag.substringBefore('-')==locale.language } ?: languages.first()
}
val LocalLanguage=staticCompositionLocalOf { languages.first() }
internal val translations by lazy {
    (uiCatalog+"\n"+settingsCatalog+"\n"+serviceCatalog+"\n"+callCatalog).lineSequence().filter(String::isNotBlank).associate { line ->
        val row=line.trim().split('|'); require(row.size==languages.size && row.none(String::isBlank)) { row.first() }
        row.first() to row
    }
}
private const val callCatalog="""
Connection|连接方式|連線方式|接続先|연결|Conexión|Connexion|Verbindung|Conexão|Connessione|Подключение
Direct|直连|直連|直接|직접 연결|Directa|Directe|Direkt|Direta|Diretta|Напрямую
Custom|自定义|自訂|カスタム|사용자 지정|Personalizada|Personnalisée|Eigene|Personalizada|Personalizzata|Свой адрес
Direct (recommended)|直连（推荐）|直連（建議）|直接接続（推奨）|직접 연결 (권장)|Directa (recomendada)|Directe (conseillée)|Direkt (empfohlen)|Direta (recomendada)|Diretta (consigliata)|Напрямую (рекомендуется)
Cloudflare Worker (backup)|Cloudflare Worker（备用）|Cloudflare Worker（備用）|Cloudflare Worker（予備）|Cloudflare Worker (백업)|Cloudflare Worker (respaldo)|Cloudflare Worker (secours)|Cloudflare Worker (Ersatz)|Cloudflare Worker (reserva)|Cloudflare Worker (riserva)|Cloudflare Worker (резерв)
Switch to direct?|切换到直连？|切換到直連？|直接接続に切り替えますか？|직접 연결로 변경할까요?|¿Cambiar a conexión directa?|Passer en connexion directe ?|Direkt verbinden?|Usar conexão direta?|Passare alla connessione diretta?|Подключиться напрямую?
Check direct before switching|直连西安网关可以减少一次转发。连接测试通过后才会切换。当前地址：|直連西安閘道可減少一次轉送。測試通過後才會切換。目前位址：|接続テスト後に切り替えます。現在：|테스트에 성공한 후 변경합니다. 현재 주소:|Solo se cambiará tras comprobar la conexión. Actual:|Changement après vérification. Adresse actuelle :|Wechsel nur nach erfolgreichem Test. Aktuell:|A troca só ocorre após o teste. Atual:|Cambio solo dopo la verifica. Attuale:|Смена только после проверки. Сейчас:
Keep current connection|保留当前连接|保留目前連線|現在の接続を維持|현재 연결 유지|Mantener conexión|Garder la connexion|Verbindung behalten|Manter conexão|Mantieni connessione|Оставить как есть
Reconnecting…|正在重新连接…|重新連線中…|再接続中…|다시 연결 중…|Reconectando…|Reconnexion…|Verbinde erneut…|Reconectando…|Riconnessione…|Переподключение…
Direct unavailable · choose the backup in Settings|直连暂不可用，请在设置的「连接方式」中选备用入口|直連暫不可用，請在設定中選備用連線|直接接続できません。設定で予備を選択してください|직접 연결 불가 · 설정에서 백업을 선택하세요|Sin conexión directa. Elige el respaldo en Ajustes|Connexion directe indisponible. Choisissez le secours dans Réglages|Direkt nicht verfügbar. Ersatz in Einstellungen wählen|Conexão direta indisponível. Selecione a reserva nos ajustes|Connessione diretta non disponibile. Scegli la riserva nelle impostazioni|В настройках выберите резервное подключение
Use HTTPS with no path or /orange|请填写 HTTPS 地址，路径仅支持 /orange|請填寫 HTTPS 位址，路徑僅支援 /orange|HTTPS のパスは /orange のみ|HTTPS 주소 또는 /orange 경로만 지원|Usa HTTPS sin ruta o con /orange|HTTPS sans chemin ou avec /orange|HTTPS ohne Pfad oder mit /orange|Use HTTPS sem caminho ou /orange|HTTPS senza percorso o con /orange|HTTPS без пути или с /orange
Voice model|语音模型|語音模型|音声モデル|음성 모델|Modelo de voz|Modèle vocal|Sprachmodell|Modelo de voz|Modello vocale|Голосовая модель
Standard mode|标准模式|標準模式|標準|표준|Estándar|Standard|Standard|Padrão|Standard|Обычный режим
Deep mode · slower first reply|深度模式 · 推理更充分，首次回应较慢|深度模式 · 首次回應較慢|深い思考・最初の応答が遅め|심층 모드 · 첫 응답이 느림|Profundo · respuesta inicial más lenta|Approfondi · première réponse plus lente|Tiefgehend · längere erste Antwortzeit|Profundo · primeira resposta mais lenta|Profonda · prima risposta più lenta|Глубокий режим · первый ответ медленнее
Companion mode · expressive, proactive audio|陪伴模式 · 感知情绪，主动回应|陪伴模式 · 感知情緒，主動回應|対話モード・感情に応じて発話|동반 모드 · 감정에 맞춘 대화|Compañía · diálogo expresivo y proactivo|Compagnie · voix expressive et proactive|Begleitung · einfühlsam und proaktiv|Companhia · voz expressiva e proativa|Compagnia · voce espressiva e proattiva|Собеседник · эмоции и инициатива
Model unavailable · try standard mode|该模型暂不可用，请切回标准模式|此模型暫時無法使用，請切回標準模式|標準モードに切り替えてください|표준 모드로 변경하세요|Modelo no disponible. Prueba el estándar|Modèle indisponible. Essayez le mode standard|Modell nicht verfügbar. Standard wählen|Modelo indisponível. Use o padrão|Modello non disponibile. Usa lo standard|Модель недоступна. Выберите обычный режим
System touch feedback is off|系统触感已关闭。请在系统设置中打开「触摸振动」或「触感反馈」，长按小橙才会振动。|系統觸感已關閉。請開啟觸覺回饋。|システムの触覚フィードバックが無効です|시스템 터치 진동이 꺼져 있습니다|La vibración táctil del sistema está desactivada|Retour tactile du système désactivé|Systemvibration bei Berührung ist aus|Vibração ao toque desativada no sistema|Feedback aptico di sistema disattivato|Системная вибрация при касании отключена
Hold Orange to feel a pulse|长按小橙体验连续触感，松手即停|長按小橙體驗連續觸感，放開即停|長押しで振動します|길게 누르면 진동합니다|Mantén pulsado para sentir la vibración|Maintenez le doigt pour sentir les vibrations|Für Vibration gedrückt halten|Mantenha pressionado para vibrar|Tieni premuto per sentire la vibrazione|Удерживайте для вибрации
System sound settings|系统声音与振动设置|系統聲音與震動設定|システムの音設定|시스템 소리 설정|Sonido del sistema|Réglages sonores du système|Systemtöne|Sons do sistema|Suoni di sistema|Звуки системы
Chat history|历史会话|歷史對話|会話履歴|대화 기록|Historial de chats|Historique|Chatverlauf|Histórico de conversas|Cronologia chat|История чатов
Draft|草稿|草稿|下書き|초안|Borrador|Brouillon|Entwurf|Rascunho|Bozza|Черновик
Automatic access unavailable|服务暂未开放自动接入，请稍后再试|服務尚未開放自動連線，請稍後再試|自動接続は利用できません|자동 연결을 사용할 수 없습니다|Acceso automático no disponible|Accès automatique indisponible|Automatischer Zugang nicht verfügbar|Acesso automático indisponível|Accesso automatico non disponibile|Автоматический доступ недоступен
Automatic access by default|默认自动接入。只有私有服务需要填写令牌。|預設自動連線。只有私有服務需要權杖。|通常は自動接続。トークンはプライベート用です。|자동 연결 · 개인 서버만 토큰 필요|Acceso automático. Token solo para servidores privados.|Accès automatique. Jeton pour serveurs privés uniquement.|Automatisch. Token nur für private Server.|Acesso automático. Token só para servidores privados.|Accesso automatico. Token solo per server privati.|Автодоступ. Токен только для частных серверов.
Busy · try again shortly|请求频繁，请稍后再试|請求頻繁，請稍後再試|しばらくしてから再試行してください|잠시 후 다시 시도하세요|Inténtalo más tarde|Réessayez bientôt|Bitte später erneut versuchen|Tente mais tarde|Riprova fra poco|Повторите чуть позже
History stays on this device|会话和草稿保存在本机。继续聊天时会发送最近的对话作为上下文，不保存录音。|對話與草稿保存在本機。繼續時會傳送最近的對話，不儲存錄音。|会話と下書きは端末に保存。再開時は直近の会話を送信。録音は保存しません。|대화와 초안은 기기에 저장됩니다. 재개 시 최근 대화만 전송하며 녹음은 저장하지 않습니다.|Chats y borradores locales. Al continuar se envía contexto reciente. No se guarda audio.|Conversations et brouillons locaux. À la reprise, le contexte récent est envoyé. Aucun audio conservé.|Chats und Entwürfe lokal. Beim Fortsetzen wird der letzte Kontext gesendet. Keine Audioaufnahmen.|Conversas e rascunhos locais. Ao retomar, envia o contexto recente. Sem gravações.|Chat e bozze locali. Alla ripresa si invia il contesto recente. Nessuna registrazione.|Чаты и черновики на устройстве. При продолжении отправляется недавний контекст. Звук не сохраняется.
Full-screen call|全屏通话|全螢幕通話|全画面通話|전체 화면 통화|Llamada a pantalla completa|Appel plein écran|Vollbildanruf|Chamada em tela cheia|Chiamata a schermo intero|Звонок на весь экран
Hang up|挂断|掛斷|通話を終了|통화 종료|Colgar|Raccrocher|Auflegen|Desligar|Riaggancia|Завершить звонок
Mute|麦克风静音|麥克風靜音|ミュート|마이크 음소거|Silenciar|Couper le micro|Stummschalten|Silenciar|Disattiva microfono|Выключить микрофон
Unmute|取消静音|取消靜音|ミュート解除|음소거 해제|Activar micrófono|Réactiver le micro|Mikrofon an|Ativar microfone|Attiva microfono|Включить микрофон
Muted|已静音|已靜音|ミュート中|음소거 중|Silenciado|Micro coupé|Stumm|Sem som|Microfono spento|Микрофон выключен
Return to chat|收起通话|收起通話|チャットに戻る|채팅으로 돌아가기|Volver al chat|Retour au chat|Zurück zum Chat|Voltar ao chat|Torna alla chat|Назад к чату
Speak now · connecting|可以说话 · 正在连接|可以說話 · 正在連線|今すぐ話せます · 接続中|말하세요 · 연결 중|Habla · Conectando|Parlez · Connexion|Jetzt sprechen · Verbinde|Pode falar · Conectando|Parla · Connessione|Говорите · Подключение
Disconnected|连接已断开|連線已中斷|切断されました|연결 끊김|Desconectado|Déconnecté|Getrennt|Desconectado|Disconnesso|Соединение прервано
Reconnect|重新连接|重新連線|再接続|다시 연결|Reconectar|Reconnecter|Neu verbinden|Reconectar|Riconnetti|Подключиться снова
Live voice privacy|普通语音和全屏通话都实时传输声音。可以直接插话，字幕不会作为消息发送。|一般語音與全螢幕通話都即時傳送聲音。可隨時插話，字幕不作為訊息傳送。|どちらの画面でも音声をリアルタイム送信。割り込み可能で、字幕は送信しません。|두 화면 모두 실시간 음성을 전송합니다. 끼어들 수 있으며 자막은 보내지 않습니다.|Ambas vistas transmiten audio en vivo. Puedes interrumpir. No se envían subtítulos.|Les deux vues transmettent le son en direct. Vous pouvez interrompre. Les sous-titres ne sont pas envoyés.|Beide Ansichten übertragen Live-Audio. Du kannst unterbrechen. Untertitel werden nicht gesendet.|Ambas as telas transmitem áudio ao vivo. Pode interromper. As legendas não são enviadas.|Entrambe le viste inviano audio in diretta. Puoi interrompere. I sottotitoli non vengono inviati.|Оба режима передают живой звук. Можно перебивать. Субтитры не отправляются.
Reference samples|同名参考样音，实际 Live 音色可能有所不同。|同名參考試聽，實際 Live 音色可能有所不同。|同名の参考音声です。Live の声とは異なる場合があります。|같은 이름의 샘플이며 실제 Live 음성과 다를 수 있습니다.|Muestras de referencia. La voz de Live puede variar.|Extraits de référence. La voix Live peut varier.|Hörproben gleichnamiger Stimmen. Live kann anders klingen.|Amostras de referência. A voz ao vivo pode variar.|Esempi di riferimento. La voce Live può variare.|Примеры одноимённых голосов. Звук в Live может отличаться.
Preview voice|试听|試聽|試聴|미리 듣기|Escuchar|Écouter|Anhören|Ouvir|Ascolta|Прослушать
Voice samples|点音色选用并试听，右侧播放键可单独试听。|點音色選用並試聽，右側可單獨試聽。|音声を選んで試聴。右の再生は試聴のみ。|선택하여 듣거나 오른쪽 버튼으로 미리 들어 보세요.|Toca una voz para elegirla o ▶ solo para escuchar.|Touchez une voix pour la choisir ou ▶ pour écouter seulement.|Stimme antippen zum Auswählen oder ▶ nur zum Anhören.|Toque na voz para selecionar ou ▶ só para ouvir.|Tocca una voce per sceglierla o ▶ per ascoltarla.|Нажмите на голос для выбора или ▶ только для прослушивания.
Companion color|小橙配色|小橙配色|相棒の色|친구 색상|Color del compañero|Couleur du compagnon|Begleiterfarbe|Cor do companheiro|Colore del compagno|Цвет питомца
Tangerine|鲜橙|鮮橙|オレンジ|오렌지|Naranja|Orange|Orange|Laranja|Arancio|Апельсин
Rose|桃粉|桃粉|ローズ|장미|Rosa|Rose|Rosé|Rosa|Rosa|Роза
Mint|薄荷|薄荷|ミント|민트|Menta|Menthe|Minze|Menta|Menta|Мята
Sky|天蓝|天藍|空色|하늘색|Cielo|Ciel|Himmelblau|Céu|Cielo|Небо
Lilac|丁香|丁香|ライラック|라일락|Lila|Lilas|Flieder|Lilás|Lilla|Сирень
Lemon|柠檬|檸檬|レモン|레몬|Limón|Citron|Zitrone|Limão|Limone|Лимон
"""
private const val uiCatalog="""
Language|语言|語言|言語|언어|Idioma|Langue|Sprache|Idioma|Lingua|Язык
Choose a language|选择语言|選擇語言|言語を選択|언어 선택|Elige un idioma|Choisir une langue|Sprache wählen|Escolha um idioma|Scegli una lingua|Выберите язык
Interface & voice|界面与语音识别|介面與語音辨識|表示と音声認識|화면 및 음성 인식|Interfaz y voz|Interface et voix|Anzeige und Spracheingabe|Interface e voz|Interfaccia e voce|Интерфейс и речь
Continue|继续|繼續|続ける|계속|Continuar|Continuer|Weiter|Continuar|Continua|Продолжить
Save|保存|儲存|保存|저장|Guardar|Enregistrer|Speichern|Salvar|Salva|Сохранить
Search|搜索|搜尋|検索|검색|Buscar|Rechercher|Suchen|Buscar|Cerca|Поиск
No matches|没有匹配结果|找不到結果|該当なし|검색 결과 없음|Sin resultados|Aucun résultat|Keine Treffer|Sem resultados|Nessun risultato|Ничего не найдено
Hello, I’m Orange|你好，我是小橙|你好，我是小橙|こんにちは、オレンジです|안녕하세요, 오렌지예요|Hola, soy Orange|Bonjour, c’est Orange|Hallo, ich bin Orange|Olá, sou Orange|Ciao, sono Orange|Привет, я Оранж
Tap to spin|轻点小橙转个圈|輕點小橙轉個圈|タップして回転|탭해서 회전|Toca para girar|Toucher pour tourner|Zum Drehen tippen|Toque para girar|Tocca per ruotare|Коснитесь для вращения
Get started|开始对话|開始對話|はじめる|시작하기|Empezar|Commencer|Los geht’s|Começar|Inizia|Начать
What’s on your mind?|想聊点什么？|想聊點什麼？|何を話しましょう？|무슨 이야기를 할까요?|¿De qué hablamos?|On parle de quoi ?|Worüber reden wir?|Vamos conversar?|Di cosa parliamo?|О чём поговорим?
Message|消息|訊息|メッセージ|메시지|Mensaje|Message|Nachricht|Mensagem|Messaggio|Сообщение
Send|发送|傳送|送信|보내기|Enviar|Envoyer|Senden|Enviar|Invia|Отправить
Start voice|开始语音|開始語音|音声を開始|음성 시작|Iniciar voz|Démarrer la voix|Sprechen|Iniciar voz|Avvia voce|Начать разговор
Stop voice|停止语音|停止語音|音声を停止|음성 중지|Detener voz|Arrêter la voix|Aufnahme beenden|Parar voz|Ferma voce|Остановить запись
Listening|正在聆听|正在聆聽|聞いています|듣고 있어요|Escuchando|À l’écoute|Ich höre zu|Ouvindo|In ascolto|Слушаю
Speaking|正在说话|正在說話|話しています|말하고 있어요|Hablando|En train de parler|Antwort läuft|Falando|Sto parlando|Говорю
Thinking…|正在想…|正在想…|考え中…|생각 중…|Pensando…|Réflexion…|Denke nach…|Pensando…|Sto pensando…|Думаю…
Connecting…|正在连接…|正在連線…|接続中…|연결 중…|Conectando…|Connexion…|Verbinden…|Conectando…|Connessione…|Подключение…
Recording · connecting|正在收音 · 连接中|正在收音 · 連線中|録音中・接続中|녹음 중 · 연결 중|Grabando · conectando|Enregistrement · connexion|Aufnahme · Verbinden|Gravando · conectando|Registro · connessione|Запись · подключение
Stop playback|停止播放|停止播放|再生停止|재생 중지|Detener audio|Arrêter la lecture|Wiedergabe stoppen|Parar áudio|Ferma audio|Остановить звук
Open menu|打开侧栏|開啟側欄|メニューを開く|메뉴 열기|Abrir menú|Ouvrir le menu|Menü öffnen|Abrir menu|Apri menu|Открыть меню
Close menu|收起侧栏|關閉側欄|メニューを閉じる|메뉴 닫기|Cerrar menú|Fermer le menu|Menü schließen|Fechar menu|Chiudi menu|Закрыть меню
Chat|主聊天|主聊天|チャット|채팅|Chat|Discussion|Chat|Conversa|Chat|Чат
Tools|对话工具|對話工具|ツール|도구|Herramientas|Outils|Werkzeuge|Ferramentas|Strumenti|Инструменты
Paste|粘贴|貼上|貼り付け|붙여넣기|Pegar|Coller|Einfügen|Colar|Incolla|Вставить
Clipboard is empty|剪贴板没有文字|剪貼簿沒有文字|テキストがありません|텍스트가 없습니다|Portapapeles vacío|Presse-papiers vide|Zwischenablage leer|Área de transferência vazia|Appunti vuoti|Буфер обмена пуст
New chat|新对话|新對話|新しいチャット|새 채팅|Nuevo chat|Nouveau chat|Neuer Chat|Nova conversa|Nuova chat|Новый чат
This chat|本次对话|本次對話|このチャット|현재 채팅|Este chat|Cette discussion|Dieser Chat|Esta conversa|Questa chat|Этот чат
No messages yet|还没有消息|還沒有訊息|メッセージはありません|메시지가 없습니다|No hay mensajes|Aucun message|Noch keine Nachrichten|Sem mensagens|Nessun messaggio|Сообщений пока нет
Expand|展开|展開|すべて表示|펼치기|Mostrar|Afficher|Anzeigen|Expandir|Espandi|Развернуть
Collapse|收起|收合|折りたたむ|접기|Contraer|Réduire|Einklappen|Recolher|Riduci|Свернуть
Delete group|删除消息组|刪除訊息組|グループを削除|그룹 삭제|Borrar grupo|Supprimer le groupe|Gruppe löschen|Excluir grupo|Elimina gruppo|Удалить группу
"""
private const val settingsCatalog="""
Settings|设置|設定|設定|설정|Ajustes|Réglages|Einstellungen|Configurações|Impostazioni|Настройки
Back|返回|返回|戻る|뒤로|Atrás|Retour|Zurück|Voltar|Indietro|Назад
Close|关闭|關閉|閉じる|닫기|Cerrar|Fermer|Schließen|Fechar|Chiudi|Закрыть
Voice|语音与音色|語音與音色|音声|음성|Voz|Voix|Stimme|Voz|Voce|Голос
Appearance|外观与动效|外觀與動效|外観と動き|화면 및 동작|Apariencia|Apparence|Darstellung|Aparência|Aspetto|Оформление
Sound & haptics|声音与触感|聲音與觸感|サウンドと触覚|소리 및 진동|Sonido y vibración|Son et vibrations|Ton und Haptik|Som e vibração|Suoni e vibrazioni|Звук и вибрация
Privacy|隐私与数据|隱私與資料|プライバシー|개인정보|Privacidad|Confidentialité|Datenschutz|Privacidade|Privacy|Конфиденциальность
About Orange Live|关于 Orange Live|關於 Orange Live|Orange Live について|Orange Live 정보|Acerca de Orange Live|À propos d’Orange Live|Über Orange Live|Sobre o Orange Live|Info su Orange Live|Об Orange Live
Version|版本|版本|バージョン|버전|Versión|Version|Version|Versão|Versione|Версия
Developer options|开发者选项|開發者選項|開発者向け設定|개발자 옵션|Opciones de desarrollo|Options de développement|Entwickleroptionen|Opções do desenvolvedor|Opzioni sviluppatore|Для разработчиков
Theme|主题|主題|テーマ|테마|Tema|Thème|Design|Tema|Tema|Тема
System|跟随系统|跟隨系統|システム|시스템|Sistema|Système|System|Sistema|Sistema|Система
Light|日间|日間|ライト|라이트|Claro|Clair|Hell|Claro|Chiaro|Светлая
Dark|夜间|夜間|ダーク|다크|Oscuro|Sombre|Dunkel|Escuro|Scuro|Тёмная
Material|界面材质|介面材質|質感|스타일|Material|Matière|Material|Material|Materiale|Материал
Plain|纯净|純淨|シンプル|기본|Simple|Simple|Schlicht|Simples|Semplice|Простой
Lens|透镜|透鏡|レンズ|렌즈|Lente|Lentille|Linse|Lente|Lente|Линза
Drag the lens|左右拖动透镜|左右拖曳透鏡|レンズをドラッグ|렌즈 드래그|Arrastra la lente|Glisser la lentille|Linse ziehen|Arraste a lente|Trascina la lente|Перетащите линзу
Voice preview|语音动效预览|語音動效預覽|音声効果のプレビュー|음성 효과 미리 보기|Vista previa de voz|Aperçu vocal|Sprachvorschau|Prévia de voz|Anteprima voce|Анимация голоса
Reduce motion|减弱动态效果|減少動態效果|動きを減らす|동작 줄이기|Reducir movimiento|Réduire les animations|Bewegung reduzieren|Reduzir movimento|Riduci movimento|Меньше анимации
Power saver|省电绘制|省電繪製|省電力|절전 모드|Ahorro de energía|Économie d’énergie|Energiesparen|Economia de energia|Risparmio energetico|Энергосбережение
Sound effects|按键音效|按鍵音效|効果音|효과음|Efectos de sonido|Effets sonores|Töne|Efeitos sonoros|Effetti sonori|Звуковые эффекты
Haptics|触感反馈|觸覺回饋|触覚フィードバック|햅틱|Vibración|Vibrations|Haptik|Vibração|Feedback aptico|Виброотклик
Live captions|双向实时转写|雙向即時轉寫|リアルタイム字幕|실시간 자막|Subtítulos en vivo|Sous-titres en direct|Live-Untertitel|Legendas ao vivo|Sottotitoli in diretta|Живые субтитры
Play AI voice|播放 AI 语音|播放 AI 語音|AI 音声を再生|AI 음성 재생|Reproducir voz IA|Lire la voix IA|KI-Stimme abspielen|Reproduzir voz de IA|Riproduci voce IA|Голос ИИ
Clear chat|清空对话|清空對話|チャットを消去|채팅 지우기|Borrar chat|Effacer le chat|Chat leeren|Limpar conversa|Cancella chat|Очистить чат
This cannot be undone.|清空后无法恢复。|清空後無法復原。|元に戻せません。|되돌릴 수 없습니다.|No se puede deshacer.|Action irréversible.|Nicht rückgängig zu machen.|Não é possível desfazer.|Non si può annullare.|Это действие необратимо.
Cancel|取消|取消|キャンセル|취소|Cancelar|Annuler|Abbrechen|Cancelar|Annulla|Отмена
Confirm|确认|確認|確認|확인|Confirmar|Confirmer|Bestätigen|Confirmar|Conferma|Подтвердить
Chat stays in memory. Online audio and text are sent to the service.|对话只保留在内存里。联网时音频和文字会发送至服务端。|對話僅存於記憶體。連線時音訊及文字會傳送至伺服器。|履歴はメモリ内のみ。接続時は音声と文字をサービスに送信します。|채팅은 메모리에만 남습니다. 연결 시 음성과 텍스트가 서버로 전송됩니다.|El chat queda en memoria. Se envían audio y texto al servicio en línea.|Le chat reste en mémoire. En ligne, le son et le texte sont envoyés au service.|Chat nur im Speicher. Online werden Audio und Text an den Dienst gesendet.|A conversa fica na memória. Áudio e texto são enviados ao serviço online.|La chat resta in memoria. Audio e testo sono inviati al servizio online.|Чат хранится в памяти. При подключении звук и текст отправляются сервису.
"""
private const val serviceCatalog="""
Pair device|配对设备|配對裝置|端末を登録|기기 연결|Vincular equipo|Associer l’appareil|Gerät koppeln|Parear dispositivo|Associa dispositivo|Подключить устройство
Access token|访问令牌|存取權杖|アクセストークン|접근 토큰|Token de acceso|Jeton d’accès|Zugriffstoken|Token de acesso|Token di accesso|Токен доступа
Enter your personal access token, not the provider key.|只填写个人访问令牌，不要填写上游密钥。|只輸入個人存取權杖，不要輸入供應商金鑰。|個人用トークンを入力してください。プロバイダの鍵は不要です。|개인 토큰만 입력하세요. 공급자 키는 입력하지 마세요.|Usa tu token personal, no la clave del proveedor.|Utilisez votre jeton personnel, pas la clé du fournisseur.|Nur persönliches Token, kein Anbieterschlüssel.|Use o token pessoal, não a chave do provedor.|Usa il token personale, non la chiave del fornitore.|Введите личный токен, а не ключ провайдера.
Use default|恢复默认地址|還原預設網址|既定に戻す|기본 주소|Usar predeterminado|Par défaut|Standardadresse|Usar padrão|Predefinito|По умолчанию
Remove pairing|移除配对|移除配對|登録を解除|연결 해제|Desvincular|Dissocier|Kopplung löschen|Desemparelhar|Dissocia|Отключить устройство
Exit preview|退出预览|退出預覽|プレビューを終了|미리 보기 종료|Salir de la vista previa|Quitter l’aperçu|Vorschau beenden|Sair da prévia|Esci dall’anteprima|Выйти из просмотра
Local preview|本地预览|本機預覽|ローカルプレビュー|로컬 미리 보기|Vista local|Aperçu local|Lokale Vorschau|Prévia local|Anteprima locale|Локальный просмотр
Local only · no AI replies|仅本地显示 · 不生成 AI 回复|僅本機顯示 · 不產生 AI 回覆|ローカルのみ・AI 返信なし|로컬 전용 · AI 응답 없음|Solo local · sin IA|Local uniquement · sans IA|Nur lokal · keine KI-Antwort|Somente local · sem IA|Solo locale · nessuna IA|Локально · без ответов ИИ
Checking…|正在验证…|正在驗證…|確認中…|확인 중…|Verificando…|Vérification…|Prüfen…|Verificando…|Verifica…|Проверка…
Connected|已连接|已連線|接続済み|연결됨|Conectado|Connecté|Verbunden|Conectado|Connesso|Подключено
Check your access token|请检查访问令牌|請檢查存取權杖|トークンを確認してください|토큰을 확인하세요|Revisa el token|Vérifiez le jeton|Token prüfen|Verifique o token|Verifica il token|Проверьте токен
Use an HTTPS origin without a path|请输入不带路径的 HTTPS 根地址|請輸入不含路徑的 HTTPS 網址|HTTPS のルート URL を入力|HTTPS 기본 주소를 입력하세요|Usa una URL base HTTPS|Utilisez une URL racine HTTPS|HTTPS-Stammadresse angeben|Use o endereço raiz HTTPS|Usa un indirizzo base HTTPS|Укажите корневой адрес HTTPS
Connection failed · try again|连接失败，请重试|連線失敗，請重試|接続失敗・再試行してください|연결 실패 · 다시 시도하세요|Falló la conexión · reintenta|Échec de connexion · réessayer|Verbindung fehlgeschlagen · erneut versuchen|Falha na conexão · tente novamente|Connessione non riuscita · riprova|Ошибка подключения · повторите
Microphone permission required|请允许使用麦克风|請允許使用麥克風|マイクの許可が必要です|마이크 권한이 필요합니다|Permite el micrófono|Autorisez le microphone|Mikrofonzugriff erlauben|Permita o microfone|Consenti il microfono|Разрешите доступ к микрофону
Audio unavailable|音频设备不可用|音訊裝置無法使用|音声を使用できません|오디오 사용 불가|Audio no disponible|Audio indisponible|Audio nicht verfügbar|Áudio indisponível|Audio non disponibile|Аудио недоступно
Connection timed out|连接超时，请重试|連線逾時，請重試|接続タイムアウト|연결 시간 초과|Tiempo agotado|Délai dépassé|Zeitüberschreitung|Tempo esgotado|Tempo scaduto|Время ожидания истекло
Unable to save securely|无法安全保存令牌|無法安全儲存權杖|安全に保存できません|안전하게 저장할 수 없음|No se pudo guardar de forma segura|Enregistrement sécurisé impossible|Sicheres Speichern fehlgeschlagen|Erro ao salvar com segurança|Salvataggio sicuro non riuscito|Не удалось безопасно сохранить
"""
