/*
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Exact Git-blob old-vs-new v1 wire acceptance equivalence, test-only. */
public final class M3IdeDeltaRegressionDiffMain {
    private M3IdeDeltaRegressionDiffMain() {}
    private static int checks;
    private static void verify(byte[] input) throws Exception {
        boolean oldAccept=false,newAccept=false;
        M3IdeDeltaWireLegacy.Packet left=null;
        M3IdeDeltaWire.Packet right=null;
        try {left=M3IdeDeltaWireLegacy.decode(input);oldAccept=true;}
        catch (IOException | IllegalArgumentException expected) { /* expected refusal */ }
        try {right=M3IdeDeltaWire.decode(input);newAccept=true;}
        catch (IOException | IllegalArgumentException expected) { /* expected refusal */ }
        if (oldAccept!=newAccept)throw new AssertionError("acceptance changed: "+new String(input,StandardCharsets.UTF_8));
        if (oldAccept) {
            if (!left.provider().equals(right.provider())||!left.project().equals(right.project())
                    ||!left.kind().name().equals(right.kind().name())||left.complete()!=right.complete()
                    ||left.changes().size()!=right.changes().size())throw new AssertionError("packet identity mismatch");
            for(int i=0;i<left.changes().size();i++) {
                var a=left.changes().get(i);var b=right.changes().get(i);
                if (!a.kind().name().equals(b.kind().name())||!a.path().equals(b.path()))
                    throw new AssertionError("row mismatch");
            }
            if(!Arrays.equals(input,M3IdeDeltaWire.encode(right)))throw new AssertionError("v1 bytes drift");
        }
        checks++;
    }
    public static void main(String[] ignored) throws Exception {
        Random rng=new Random(330329L);
        String[] tokens={"alpha","é","न","界","🧪","𐐀",""};
        for(int n=0;n<5_606;n++) {
            List<M3IdeDeltaWire.Change> changes=new ArrayList<>();
            int rows=rng.nextInt(19);
            for(int i=0;i<rows;i++){
                StringBuilder path=new StringBuilder("src/").append(String.format(java.util.Locale.ROOT,"%04d",i));
                for(int j=rng.nextInt(7);j>0;j--)path.append(tokens[rng.nextInt(tokens.length)]);
                path.append(".java");
                changes.add(new M3IdeDeltaWire.Change(M3IdeDeltaWire.ChangeKind.values()[rng.nextInt(3)],path.toString()));
            }
            byte[] bytes=M3IdeDeltaWire.encode(new M3IdeDeltaWire.Packet("eclipse.m2e", "root::"+n,
                    M3IdeDeltaWire.BuildKind.INCREMENTAL,n%2==0,changes));
            int invalid=rng.nextInt(10);
            String content=new String(bytes,StandardCharsets.UTF_8);
            switch(invalid){
                case 0 -> content=content.replace("change\t","change\tBROKEN\t");
                case 1 -> content=content.replace("kind\tINCREMENTAL", "kind\tFULL");
                case 2 -> content=content.replace("complete\ttrue","complete\tTRUE");
                case 3 -> content=content.replace("\n", "\r\n");
                case 4 -> content=content.substring(0,content.length()-1);
                case 5 -> content=content+"change\tADDED\t../bad.java\n";
                case 6 -> content=content+"change\tADDED\t/a.java\n";
                case 7 -> content=content.replace("project64\t","project64\t=");
                case 8 -> content=content+"\n";
                default -> { /* valid control */ }
            }
            verify(content.getBytes(StandardCharsets.UTF_8));
        }
        System.out.println("PASS: exact Git-blob old-vs-new IDE-delta "+checks+" byte/acceptance comparisons");
    }
}
