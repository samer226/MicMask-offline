"""Makes the ready-made phrases in app/src/main/assets/phrases/ (Sounds → Phrases) with a synthetic voice, on the PC.

    python tools/phrases.py <folder of kokoro-int8-en-v0_19>

Needs sherpa-onnx, soundfile and numpy, and the model archive from the k2-fsa/sherpa-onnx "tts-models" release (Kokoro, Apache-2.0).
To change the phrases, edit TEXTS and run it again. Names are the button labels: at most 40 characters, none of \\ / : * ? " < > |
"""
import json, pathlib, shutil, sys

TEXTS = {
    "Greetings": {
        "Hello": "Hello.",
        "Hi, how are you": "Hi, how are you?",
        "Good morning": "Good morning.",
        "Good evening": "Good evening.",
        "Nice to talk to you": "It's nice to talk to you.",
        "Thanks for calling back": "Thanks for calling back.",
        "I am well, and you": "I'm doing well, thank you. And you?",
    },
    "Yes and no": {
        "Yes": "Yes.",
        "No": "No.",
        "Yes, that's right": "Yes, that's right.",
        "No, that's not right": "No, that's not right.",
        "Maybe": "Maybe. I'm not sure yet.",
        "I agree": "I agree with you.",
        "I don't agree": "I don't agree with that.",
        "I don't know": "I don't know.",
        "That works for me": "Okay, that works for me.",
        "Let me think about it": "Let me think about it.",
        "Thank you": "Thank you very much.",
        "Sorry": "I'm sorry.",
    },
    "Call quality": {
        "Can you hear me": "Can you hear me?",
        "I can hear you well": "I can hear you well.",
        "I can't hear you": "I can't hear you. Could you speak up, please?",
        "Please say that again": "Sorry, could you say that again, please?",
        "Please speak slowly": "Could you speak a little more slowly, please?",
        "The line is bad": "The line is bad. Let me call you back.",
        "One moment": "One moment, please.",
        "I'm still here": "I'm still here. Give me a few seconds to answer.",
        "I'm listening": "Go ahead, I'm listening.",
    },
    "Questions": {
        "Who is this": "Who is this, please?",
        "What is this about": "What is this about?",
        "Why do you ask": "Why do you ask?",
        "What do you mean": "What do you mean by that?",
        "Where and when": "Where and when?",
        "How much does it cost": "How much does it cost?",
        "Can you send it in writing": "Can you send me that in writing, please?",
        "What happens next": "What happens next?",
        "Is anyone else listening": "Is anyone else listening to this call?",
        "Is this recorded": "Is this call being recorded?",
    },
    "Privacy": {
        "I'd rather not say": "I'd rather not say.",
        "I don't share personal details": "I don't share personal details on the phone.",
        "I want to stay anonymous": "I want to stay anonymous.",
        "Please don't record me": "Please don't record this call.",
        "Don't use my name": "Please don't use my name.",
        "Let's change the subject": "Let's talk about something else.",
        "Let's continue in writing": "I'd prefer to continue in writing.",
        "I use a changed voice": "This is a computer voice. I use it to protect my privacy.",
    },
    "Help": {
        "I need help": "I need help, please.",
        "Please call an ambulance": "Please call an ambulance.",
        "Please call the police": "Please call the police.",
        "I am not safe": "I'm not safe here.",
        "I can't talk right now": "I can't talk right now. Please stay on the line.",
        "Please don't hang up": "Please don't hang up.",
        "I am okay": "I'm okay. Don't worry.",
        "Call me back soon": "Please call me back as soon as you can.",
    },
    "Goodbye": {
        "I have to go": "I have to go now.",
        "Talk to you later": "Talk to you later.",
        "Have a nice day": "Have a nice day.",
        "Good night": "Good night.",
        "Goodbye": "Goodbye.",
        "Not interested, goodbye": "No, thank you, I'm not interested. Goodbye.",
    },
    "Longer texts": {
        "Introduction, computer voice": "Hello. Before we start, a quick note: you are hearing a computer voice. I use it to protect my privacy. "
            "I can hear you normally, and I will answer with short sentences. Please give me a few seconds after each question.",
        "Report something anonymously": "Hello. I would like to report something, and I want to stay anonymous. I will tell you what I know, "
            "but I won't give my name, my address, or my phone number. Please tell me when you are ready to write it down.",
        "Ground rules for an interview": "Before we begin, I'd like to agree on a few rules. Please don't publish this recording. You can quote my words, "
            "but not my name, where I live, or where I work. If I say that something is off the record, please leave it out. Do you agree?",
        "Ask for a written answer": "Thank you for explaining this. I don't want to decide on the phone. Please send me everything in writing, "
            "with the price and the conditions. I will read it calmly and then get back to you.",
        "Leave a message": "Hello, this is a message for you. I can't talk right now, but I would like to hear from you. "
            "Please write to me instead of calling, and tell me when it suits you. Thank you, and goodbye.",
        "Unwanted caller": "I'm not interested in this offer. Please delete this number from your list, and don't call me again. "
            "I don't agree to any contract, and I don't agree to this call being recorded. Goodbye.",
        "I need a break": "I'm sorry, I need a short break. Nothing is wrong. Please stay on the line if you can. I will be back in a few minutes.",
        "End the call politely": "I have to finish our call now. Thank you for your time and for listening to me. "
            "If there is anything else, please send me a message. I wish you a good day. Goodbye.",
    },
}
VOICES = {"f": 0, "m": 6}   # speaker numbers of kokoro-en-v0_19: af, am_michael


def main(model):
    import numpy as np, sherpa_onnx, soundfile
    m = pathlib.Path(model)
    tts = sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=sherpa_onnx.OfflineTtsModelConfig(num_threads=4,
        kokoro=sherpa_onnx.OfflineTtsKokoroModelConfig(model=str(next(m.glob("model*.onnx"))), voices=str(m / "voices.bin"), tokens=str(m / "tokens.txt"), data_dir=str(m / "espeak-ng-data")))))
    out = pathlib.Path(__file__).parent.parent / "app/src/main/assets/phrases"
    shutil.rmtree(out, ignore_errors=True)
    index, n, secs = [], 0, 0.0
    for v in VOICES: (out / v).mkdir(parents=True)
    for group, items in TEXTS.items():
        rows = []
        for name, text in items.items():
            assert len(name) <= 40 and not set(name) & set('\\/:*?"<>|'), name
            n += 1; file = f"{n:03d}"; rows.append({"file": file, "name": name, "text": text})
            for v, sid in VOICES.items():
                a = tts.generate(text, sid=sid, speed=1.0); x = np.array(a.samples, dtype=np.float32); sr = a.sample_rate
                loud = np.flatnonzero(np.abs(x) > 0.01 * np.abs(x).max())
                x = x[max(0, loud[0] - sr // 50):loud[-1] + sr // 10].copy()   # no waiting before the first word
                f = sr // 200; x[:f] *= np.linspace(0, 1, f); x[-f:] *= np.linspace(1, 0, f)
                fr = x[:len(x) // 480 * 480].reshape(-1, 480); p = (fr ** 2).mean(1); rms = np.sqrt(p[p > p.max() / 1000].mean())
                x = x * min(0.12 / rms, 0.9 / np.abs(x).max())   # equally loud, never clipped
                soundfile.write(out / v / f"{file}.ogg", x, sr, format="OGG", subtype="VORBIS"); secs += len(x) / sr
        index.append({"group": group, "items": rows})
    (out / "index.json").write_text(json.dumps(index, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
    print(f"{n} phrases x {len(VOICES)} voices, {secs:.0f} s, {sum(f.stat().st_size for f in out.rglob('*.ogg')) / 1e6:.1f} MB")


if __name__ == "__main__":
    main(sys.argv[1])
