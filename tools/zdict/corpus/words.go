package corpus

// Vocabulary for the synthetic chat corpus. The goal is coverage of what real short chat traffic looks like
// (greetings, logistics, reactions, laughter, emoji, numbers/times, URLs, file metadata) across the most common
// scripts, so the trained dictionary has useful back-references for typical payloads.

var phrasesEN = []string{
	"hey", "hi", "hello", "hey there", "good morning", "good night", "morning!", "night night",
	"how are you?", "how's it going?", "what's up?", "all good?", "you there?", "are you free?",
	"ok", "okay", "ok cool", "sounds good", "sounds great", "perfect", "great", "nice", "awesome", "amazing",
	"cool", "sure", "yes", "yeah", "yep", "no", "nope", "not yet", "maybe", "probably", "definitely",
	"thanks", "thank you", "thanks so much", "thank you so much!", "thx", "ty", "no worries", "no problem",
	"np", "you're welcome", "anytime", "sorry", "so sorry", "my bad", "oops", "lol", "haha", "hahaha",
	"lmao", "omg", "wow", "really?", "seriously?", "no way", "wait what", "for real", "same", "me too",
	"i know right", "exactly", "agreed", "true", "fair enough", "got it", "makes sense", "i see",
	"on my way", "omw", "running late", "running a bit late", "be there in 5", "be there in 10 min",
	"almost there", "here", "i'm here", "outside", "downstairs", "at the door", "just arrived", "just left",
	"leaving now", "leaving in 5", "stuck in traffic", "traffic is crazy", "train is delayed", "bus is late",
	"see you soon", "see you later", "see you tomorrow", "see you there", "see ya", "talk later", "ttyl",
	"call me", "call me when you can", "can you call me?", "can't talk right now", "in a meeting",
	"i'll call you back", "missed your call", "sorry missed your call", "call you in 5", "free to talk?",
	"what time?", "what time works for you?", "where are you?", "where should we meet?", "when are you coming?",
	"tomorrow?", "tonight?", "this weekend?", "next week?", "today works", "tomorrow works", "let me check",
	"let me know", "let me know when you're free", "let me know if you need anything", "keep me posted",
	"did you see this?", "check this out", "look at this", "have you seen this", "just sent it", "sent!",
	"can you send me the address?", "send me the location", "sharing my location", "here's the address",
	"what's the plan?", "dinner tonight?", "lunch?", "coffee?", "drinks later?", "want to grab food?",
	"i'm hungry", "order me a coffee", "flat white please", "pizza or sushi?", "i'll bring snacks",
	"happy birthday!", "happy birthday 🎉", "congrats!", "congratulations!!", "well done", "proud of you",
	"good luck", "good luck today!", "you got this", "feel better soon", "get well soon", "take care",
	"miss you", "love you", "love you too", "hugs", "xoxo", "can't wait", "so excited", "so tired",
	"long day", "busy day", "almost done", "done!", "finished", "working late", "at work", "at home",
	"at the gym", "in the car", "driving", "can't text, driving", "boarding now", "just landed",
	"flight delayed", "landed safely", "home safe", "made it home", "good night, sleep well", "sweet dreams",
	"the meeting is at 3pm", "meeting moved to 4", "call at 10?", "standup in 5", "joining the call now",
	"can you review the doc?", "updated the document", "please check the file", "attached the invoice",
	"payment sent", "i sent the money", "how much do i owe you?", "split the bill?", "i'll pay you back",
	"did you get my message?", "did you get the photos?", "the video won't load", "network is bad here",
	"signal is terrible", "my battery is dying", "phone is about to die", "charging my phone",
	"i'm not sure", "i don't know", "idk", "no idea", "good question", "let's see", "we'll see",
	"that's hilarious", "that's so funny", "i can't stop laughing", "dead 😂", "crying 😭", "same lol",
	"please", "pls", "plz", "asap", "brb", "btw", "fyi", "imo", "tbh", "nvm", "jk", "ikr", "irl",
}

var phrasesES = []string{
	"hola", "buenos días", "buenas noches", "¿qué tal?", "¿cómo estás?", "todo bien", "muy bien", "gracias",
	"muchas gracias", "de nada", "vale", "dale", "perfecto", "claro", "sí", "no", "ya voy", "voy en camino",
	"llego en 5 minutos", "estoy aquí", "¿dónde estás?", "nos vemos", "hasta luego", "hasta mañana",
	"te llamo luego", "jajaja", "jaja", "qué bueno", "feliz cumpleaños", "te quiero", "un abrazo", "cuídate",
}

var phrasesPT = []string{
	"oi", "olá", "bom dia", "boa noite", "tudo bem?", "tudo bom", "obrigado", "obrigada", "valeu", "beleza",
	"tá bom", "certo", "sim", "não", "já estou indo", "chego em 5 minutos", "cadê você?", "até logo",
	"até amanhã", "kkkk", "kkkkk", "rsrs", "parabéns", "feliz aniversário", "te amo", "beijos", "abraço",
}

var phrasesHI = []string{
	"नमस्ते", "कैसे हो?", "मैं ठीक हूँ", "धन्यवाद", "शुक्रिया", "हाँ", "नहीं", "ठीक है", "अच्छा", "चलो",
	"मैं आ रहा हूँ", "कहाँ हो?", "कल मिलते हैं", "जन्मदिन मुबारक", "बहुत बढ़िया", "हाहा", "शुभ रात्रि",
	"kya haal hai", "theek hai", "haan", "nahi", "acha", "chalo", "kal milte hain", "bas aa raha hoon",
}

var phrasesAR = []string{
	"مرحبا", "السلام عليكم", "وعليكم السلام", "كيف حالك؟", "الحمد لله", "شكرا", "شكرا جزيلا", "عفوا",
	"نعم", "لا", "تمام", "ان شاء الله", "ما شاء الله", "أنا في الطريق", "وصلت", "أين أنت؟", "مع السلامة",
	"تصبح على خير", "صباح الخير", "مساء الخير", "عيد ميلاد سعيد", "هههه",
}

var phrasesID = []string{
	"halo", "selamat pagi", "selamat malam", "apa kabar?", "baik", "terima kasih", "makasih", "sama-sama",
	"iya", "nggak", "oke", "siap", "otw", "udah sampai", "di mana?", "sampai jumpa", "wkwk", "wkwkwk",
}

var phrasesFR = []string{
	"salut", "bonjour", "bonsoir", "ça va?", "ça va bien", "merci", "merci beaucoup", "de rien", "oui",
	"non", "d'accord", "j'arrive", "à plus", "à demain", "bisous", "mdr", "bonne nuit",
}

var phrasesDE = []string{
	"hallo", "guten morgen", "gute nacht", "wie geht's?", "danke", "danke schön", "bitte", "ja", "nein",
	"alles klar", "bin unterwegs", "bis später", "bis morgen", "tschüss", "haha",
}

var emoji = []string{
	"😂", "❤️", "👍", "🙏", "😭", "😍", "🥰", "😊", "🔥", "🎉", "😅", "🤣", "😘", "😁", "👌", "💯", "🙌",
	"😎", "🤔", "😢", "😴", "🥳", "✨", "💪", "👏", "🤗", "😉", "🙈", "😬", "😡", "👀", "✅", "☕", "🍕",
	"🎂", "🚗", "✈️", "🏠", "📍", "📞", "📷", "🎶", "💔", "😇", "🤝", "👋",
}

var names = []string{
	"Alex", "Sam", "Maria", "John", "Priya", "Ahmed", "Ana", "Lucas", "Wei", "Yuki", "Fatima", "Carlos",
	"Emma", "Noah", "Olivia", "Liam", "Aisha", "Mateo", "Sofia", "Ravi", "Chen", "Lena", "Omar", "Zara",
	"mom", "dad", "team", "everyone", "guys",
}

var places = []string{
	"Central Station", "Main St", "the office", "Starbucks", "the airport", "Terminal 2", "City Mall",
	"the park", "Gate B12", "the hospital", "the library", "Platform 4", "Café Luna", "Hotel Plaza",
}

var domains = []string{
	"https://www.youtube.com/watch?v=", "https://youtu.be/", "https://www.instagram.com/p/",
	"https://twitter.com/", "https://x.com/", "https://www.google.com/maps/place/", "https://maps.app.goo.gl/",
	"https://open.spotify.com/track/", "https://www.tiktok.com/@", "https://docs.google.com/document/d/",
	"https://github.com/", "https://www.amazon.com/dp/", "https://en.wikipedia.org/wiki/", "https://www.reddit.com/r/",
}

var mimes = []string{
	"image/jpeg", "image/webp", "image/avif", "image/png", "image/gif", "video/mp4", "audio/ogg; codecs=opus",
	"audio/mp4", "application/pdf", "application/zip", "text/plain",
	"application/vnd.openxmlformats-officedocument.wordprocessingml.document",
	"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
}

var fileNames = []string{
	"IMG_2024", "VID_2024", "PTT-2024", "Screenshot_2024", "document", "invoice", "boarding_pass",
	"presentation", "report_final", "photo", "scan", "contract_signed", "notes", "receipt",
}

var pollQuestions = []string{
	"Where should we eat?", "What time works best?", "Which day for the trip?", "Movie tonight?",
	"Pizza or sushi?", "Who's coming on Saturday?", "Best date for the meeting?", "Vote for the theme",
}

var pollOptions = []string{
	"Pizza", "Sushi", "Tacos", "Burgers", "Indian", "Thai", "Friday", "Saturday", "Sunday", "Monday",
	"7pm", "8pm", "9pm", "Yes", "No", "Maybe", "Option A", "Option B", "Option C", "Beach", "Mountains",
}

var checklistItems = []string{
	"milk", "eggs", "bread", "coffee", "bananas", "passport", "tickets", "charger", "sunscreen",
	"book the hotel", "buy the gift", "call the plumber", "pay rent", "send the invoice", "pick up the kids",
	"water the plants", "renew insurance", "pack the bags", "print boarding pass", "order the cake",
}

var sdpLines = []string{
	"v=0", "o=- 4611731400430051336 2 IN IP4 127.0.0.1", "s=-", "t=0 0", "a=group:BUNDLE 0 1",
	"a=extmap-allow-mixed", "a=msid-semantic: WMS stream", "m=audio 9 UDP/TLS/RTP/SAVPF 111 63 9 0 8 13 110 126",
	"c=IN IP4 0.0.0.0", "a=rtcp:9 IN IP4 0.0.0.0", "a=ice-ufrag:", "a=ice-pwd:", "a=ice-options:trickle renomination",
	"a=fingerprint:sha-256 ", "a=setup:actpass", "a=mid:0", "a=sendrecv", "a=rtcp-mux",
	"a=rtpmap:111 opus/48000/2", "a=rtcp-fb:111 transport-cc", "a=fmtp:111 minptime=10;useinbandfec=1;usedtx=1",
	"a=rtpmap:63 red/48000/2", "a=fmtp:63 111/111", "a=ptime:60", "a=maxptime:120",
	"m=video 9 UDP/TLS/RTP/SAVPF 96 97 98 99", "a=rtpmap:96 VP8/90000", "a=rtcp-fb:96 goog-remb",
	"a=rtcp-fb:96 nack", "a=rtcp-fb:96 nack pli", "a=rtcp-fb:96 ccm fir", "a=rtpmap:97 rtx/90000",
	"a=fmtp:97 apt=96", "a=rtpmap:98 VP9/90000", "a=fmtp:98 profile-id=0", "a=rtpmap:99 H264/90000",
	"a=fmtp:99 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f",
	"a=ssrc-group:FID", "a=ssrc:", " cname:", "a=simulcast:send f;h;q", "a=rid:q send", "a=rid:h send",
}

var iceTemplates = []string{
	"candidate:%d 1 udp 2122260223 192.168.%d.%d %d typ host generation 0 network-id 1 network-cost 10",
	"candidate:%d 1 udp 1686052607 %d.%d.12.34 %d typ srflx raddr 0.0.0.0 rport 0 generation 0 network-cost 10",
	"candidate:%d 1 udp 41885439 10.%d.%d.1 %d typ relay raddr 0.0.0.0 rport 0 generation 0 network-cost 10",
	"candidate:%d 1 tcp 1518280447 192.168.%d.%d %d typ host tcptype passive generation 0 network-id 1",
}
