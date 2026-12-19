"""Exercise compiled PacketRate against FFprobe packet timestamps from synthetic media."""
import json
import os
from pathlib import Path
from statistics import mean
from subprocess import check_output, run
from tempfile import TemporaryDirectory

root = Path(__file__).resolve().parents[1]
java = Path(os.getenv("JAVA_HOME", "/usr")) / "bin/java"
classes = root / "app/build/tmp/kotlin-classes/release"
assert (classes / "com/zagruzchik/app/PacketRate.class").exists(), "Compile release Kotlin first"
with TemporaryDirectory() as tmp:
    helper = Path(tmp) / "Check.java"
    helper.write_text("""
import com.zagruzchik.app.PacketRate;
import java.io.*;
class Check {
    public static void main(String[] args) throws Exception {
        var meter = new PacketRate();
        var input = new BufferedReader(new InputStreamReader(System.in));
        for (String line; (line = input.readLine()) != null;) {
            var parts = line.split(" ");
            var rate = meter.accept(Long.parseLong(parts[0]), Integer.parseInt(parts[1]));
            if (rate != null) System.out.println(rate);
        }
    }
}
""")
    for codec, opts in [("mp3", ["-b:a", "192k"]), ("m4a", ["-c:a","aac","-b:a","128k"]), ("flac", [])]:
        file = Path(tmp) / ("sample." + codec)
        run(["ffmpeg","-loglevel","error","-f","lavfi","-i",
             "sine=frequency=440:sample_rate=44100:duration=15.5",*opts,str(file)],check=True)
        packets = json.loads(check_output(["ffprobe","-v","error","-select_streams","a:0",
            "-show_packets","-show_entries","packet=pts_time,size,duration_time","-of","json",str(file)]))["packets"]
        data = "".join(f"{round(float(p['pts_time'])*1e6)} {p['size']}\n" for p in packets)
        rates = list(map(int,check_output([java,"-cp",str(classes),str(helper)],input=data,text=True).split()))
        expected = sum(int(p["size"]) for p in packets)*.008/sum(float(p["duration_time"]) for p in packets)
        print(codec, rates, "reference kbps",round(expected,1))
        assert len(rates) >= 4 and abs(mean(rates)-expected) <= max(2,expected*.025)
