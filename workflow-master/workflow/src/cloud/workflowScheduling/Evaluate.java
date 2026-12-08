////
package cloud.workflowScheduling;

import java.io.*;
import java.math.*;
import org.apache.commons.math3.stat.*; // 确保添加了 commons-math3 jar包

import cloud.workflowScheduling.methods.*;
import cloud.workflowScheduling.setting.*;

public class Evaluate {
    // 浮点数精度误差常量
    public static final double E = 0.0000001; 
    
  //  private static final double DF_START = 0.00, DF_INCR = 0.01, DF_END=0.05;  
    //private static final double DF_START = 0.05, DF_INCR = 0.05, DF_END=0.5;   
   // private static final double DF_START = 0.05, DF_INCR = 0.05, DF_END=0.5;    
    private static final double DF_START = 0.01, DF_INCR = 0.01, DF_END=0.1;  
    private static final int FILE_INDEX_MAX = 5;
    private static final int[] SIZES = {50};        

 
    private static final Scheduler[] METHODS = {
        new ICPCP(), 
      //  new PSO(), 
        new ProLiS(1.5), 
      //  new ProLiS6(1.5), 
        new LACO(),
       new DBACO(),
   
        new SRS_ACO_Adaptive(),
       // new VT_SRS_ACO()
    };

    // 请确保路径正确
    static final String WORKFLOW_LOCATION = "E:\\dax";
    static final String OUTPUT_LOCATION = "E:\\1111";
    
    public static void main(String[] args) throws Exception {
        int deadlineNum = (int)((DF_END - DF_START) / DF_INCR + 1);
        
       // String[] WORKFLOWS = { "GENOME", "CYBERSHAKE", "LIGO", "MONTAGE"};
        String[] WORKFLOWS = { "GENOME", "CYBERSHAKE", "LIGO", "MONTAGE"};
        for(String workflow : WORKFLOWS){
            // 结果数组初始化
            double[][][] successResult = new double[deadlineNum][METHODS.length][FILE_INDEX_MAX * SIZES.length];
            double[][][] NCResult = new double[deadlineNum][METHODS.length][FILE_INDEX_MAX * SIZES.length]; 
            double[] refValues = new double[4];

            for(int di = 0; di <= (DF_END - DF_START) / DF_INCR; di++){ 
                for(int si = 0; si < SIZES.length; si++){            
                    int size = SIZES[si];
                    for(int fi = 0; fi < FILE_INDEX_MAX; fi++){            
                        String file = WORKFLOW_LOCATION + "\\" + workflow + "\\" + workflow + ".n." + size + "." + fi + ".dax";
                        
                        // 简单的文件存在性检查，防止路径错误导致崩溃
                        File f = new File(file);
                        if(!f.exists()) {
                            System.err.println("错误：找不到文件 -> " + file);
                            continue;
                        }

                        test(file, di, fi, si, successResult, NCResult, refValues);
                    }
                }
            }
            // 写入结果
            BufferedWriter bw = new BufferedWriter(new FileWriter(OUTPUT_LOCATION + "\\" + workflow + ".txt"));
            bw.write("used methods: ");
            for(Scheduler s : METHODS)
                bw.write(s.getClass().getSimpleName() + "\t");
            bw.write("\r\n\r\n");
            printTo(bw, successResult, "success ratio");
            printTo(bw, NCResult, "normalized cost");

            bw.write("reference values (CF, MF, CC, MC)\r\n");
            double divider = SIZES.length * FILE_INDEX_MAX * deadlineNum;
            for(double refValue : refValues)
                bw.write(refValue / divider + "\t");
            bw.close(); 
        }
    }
    
    private static void test(String file, int di, int fi, int si, double[][][] successResult,
            double[][][] NCResult, double[] refValues){
        Workflow wf = new Workflow(file);    
        Benchmarks benSched = new Benchmarks(wf); // 确保 Benchmarks 类存在
        // System.out.println("Benchmark-FastSchedule：" + benSched.getFastSchedule());
        // System.out.println("Benchmark-CheapSchedule：" + benSched.getCheapSchedule());
        
        double deadlineFactor = DF_START + DF_INCR * di; 
        double deadline = benSched.getFastSchedule().calcMakespan() + (benSched.getCheapSchedule().calcMakespan()
                - benSched.getFastSchedule().calcMakespan())* deadlineFactor;

        for(int mi = 0; mi < METHODS.length; mi++){     
            Scheduler method = METHODS[mi];
            wf.setDeadline(deadline);    
            System.out.println("Current Algorithm: " + method.getClass().getSimpleName() + " | Deadline Factor: " + String.format("%.3f", deadlineFactor));

            Solution sol = method.schedule(wf);
            if(sol == null)
                continue;
            
            int isSatisfied = sol.calcMakespan() <= deadline + E ? 1 : 0;
            if(sol.validate(wf) == false)
                throw new RuntimeException("Validation Failed for " + method.getClass().getSimpleName());
            
            // System.out.println(sol);
            successResult[di][mi][fi + si*FILE_INDEX_MAX] += isSatisfied;
            NCResult[di][mi][fi + si*FILE_INDEX_MAX] += sol.calcCost() / benSched.getCheapSchedule().calcCost();
        }
        refValues[0] += benSched.getFastSchedule().calcCost();
        refValues[1] += benSched.getFastSchedule().calcMakespan();
        refValues[2] += benSched.getCheapSchedule().calcCost();
        refValues[3] += benSched.getCheapSchedule().calcMakespan();
    }
    
    private static final java.text.DecimalFormat df = new java.text.DecimalFormat("0.000");
    static {df.setRoundingMode(RoundingMode.HALF_UP); }
    
    private static void printTo(BufferedWriter bw, double[][][] result, String resultName)throws Exception{
        bw.write(resultName + "\r\n");
        for(int di = 0; di <= (DF_END - DF_START) / DF_INCR; di++){
            String text = df.format(DF_START + DF_INCR * di) + "\t";
            for(int mi = 0; mi < METHODS.length; mi++)
                text += df.format(StatUtils.mean(result[di][mi])) + "\t";
            bw.write(text + "\r\n");
            bw.flush();
        }
        bw.write("\r\n\r\n\r\n");
    }
}
