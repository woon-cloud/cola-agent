import kr.personalagent.app.OutfitPrompt;

/**
 * 158 gate harness: 9 instructions x 4 reference descriptions = 36 cases.
 * Counts (a) cleavage present in both positive and negative prompt (conflict),
 * (b) instructed cleavage/deep-V missing from the positive prompt (neckLost).
 * Expected on 158 source: total=36 conflict=0 neckLost=0.
 */
public class Gate158Harness {
    static int total = 0, conflict = 0, neckLost = 0;

    static void run(String instruction, String exampleDesc, boolean referenceAsIs) {
        total++;
        OutfitPrompt.Request r = new OutfitPrompt.Request();
        r.instruction = instruction;
        r.exampleDesc = exampleDesc;
        r.referenceAsIs = referenceAsIs;
        r.hasPhoto = true;
        r.negativeSupported = true;
        r.detailPass = true;
        OutfitPrompt.Result o = OutfitPrompt.build(r);
        String pos = o.positive.toLowerCase();
        String neg = o.negative.toLowerCase();
        boolean posCleavage = pos.contains("cleavage");
        boolean negCleavage = neg.matches("(?s).*\\bcleavage\\b.*");
        boolean instructed = instruction.contains("가슴골") || instruction.contains("딥브이");
        if (posCleavage && negCleavage) {
            conflict++;
            System.out.println("CONFLICT [" + instruction + " | " + exampleDesc + "] pos=" + o.positive + " || neg=" + o.negative);
        }
        if (instructed && !posCleavage) {
            neckLost++;
            System.out.println("NECKLOST [" + instruction + " | " + exampleDesc + "] pos=" + o.positive);
        }
    }

    public static void main(String[] args) {
        String[] instructions = {
            "데이트룩으로 바꿔줘", "데이트룩 가슴골 보이게 바꿔줘",
            "교복룩으로 바꿔줘", "교복룩 가슴골 보이게 바꿔줘",
            "셔츠로 바꿔줘", "셔츠 가슴골 보이게 바꿔줘",
            "섹시하게 바꿔줘", "딥브이로 바꿔줘", "참고옷 그대로 입혀줘"
        };
        String[] examples = {
            "dark gray, short sleeves, shirt",
            "dark gray, short sleeves, shirt, deep plunging V-neckline",
            "black, long sleeves, dress, deep plunging",
            "white, blouse, skirt"
        };
        for (String i : instructions) {
            for (String e : examples) {
                run(i, e, i.contains("그대로"));
            }
        }
        System.out.println("total=" + total + " conflict=" + conflict + " neckLost=" + neckLost);
    }
}
