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

    // 【核心修改】：将 ProLiS4 替换为 ProLiS6
    private static final Scheduler[] METHODS = {
        new ICPCP(), 
      //  new PSO(), 
        new ProLiS(1.5), 
      //  new ProLiS6(1.5),  // 使用实现了双向反馈机制的新算法
        //new ProLiS_SRS(1.5),
        new LACO(),
       new DBACO(),
       // new E_SRS_ACO(),       w// 使用集成了 ProLiS6 的新 ACO
       // new SRS_ACO(),
        new SRS_ACO_Adaptive(),
       // new VT_SRS_ACO()
    };

    // 请确保路径正确
    static final String WORKFLOW_LOCATION = "E:\\dax";
    static final String OUTPUT_LOCATION = "E:\\";
    
    public static void main(String[] args) throws Exception {
        int deadlineNum = (int)((DF_END - DF_START) / DF_INCR + 1);
        
        // 确保 WORKFLOWS 数组中的名称与您 E:\dax 下的文件夹名称一致
        // 例如 E:\dax\GENOME\GENOME.n.50.0.dax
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
//
//
//
//package cloud.workflowScheduling;
//
//import java.io.*;
//import java.math.*;
//import org.apache.commons.math3.stat.*;
//
//import cloud.workflowScheduling.methods.*;
//import cloud.workflowScheduling.setting.*;
///*
// * Please download the DAX workflow archive from 
// * https://download.pegasus.isi.edu/misc/SyntheticWorkflows.tar.gz, 
// * unzip it and keep the DAX workflows in an appropriate position before running.
// */
//public class Evaluate {
//	//because in Java float numbers can not be precisely stored, a very small number E is added before testing whether deadline is met
//	public static final double E = 0.0000001; 
//	
//	//deadline factor.    tight, 0.005:0.005:0.05; loose, 0.05:0.05:0.5
//	private static final double DF_START = 0.01, DF_INCR = 0.01, DF_END=0.1;	
//	private static final int FILE_INDEX_MAX = 5;
//	private static final int[] SIZES = {  100, 500,1000};		//50, 100, 500
//	//new ICPCP(), new PSO(), new ProLiS(1.5),new LACO()
//	//new ProLiS(1), new ProLiS(1.5), new ProLiS(2), new ProLiS(4), new ProLiS(8), new ProLiS(Double.MAX_VALUE)
//	private static final Scheduler[] METHODS = {
//			new ICPCP(),
//			//new PSO(), 
//			new ProLiS(1.5),
//			new LACO() ,
//			new DBACO(),
//			new SRS_ACO_Adaptive()
//	};
//	//"GENOME", "CYBERSHAKE", "LIGO", "MONTAGE"    floodplain是两个两个并行，最后一个输出
//	private static final String[] WORKFLOWS = { "GENOME", "CYBERSHAKE", "LIGO", "MONTAGE"};
//	
//	static final String WORKFLOW_LOCATION = "E:\\dax";
//	static final String OUTPUT_LOCATION = "E:\\output\\output2";
//	
//	public static void main(String[] args)throws Exception{
//		int deadlineNum = (int)((DF_END-DF_START)/DF_INCR + 1);
//		
//		for(String workflow : WORKFLOWS){
//			//three dimensions of these two arrays correspond to deadlines, methods, files, respectively
//			double[][][] successResult = new double[deadlineNum][METHODS.length][FILE_INDEX_MAX * SIZES.length];
//			double[][][] NCResult = new double[deadlineNum][METHODS.length][FILE_INDEX_MAX * SIZES.length]; 
//			double[] refValues = new double[4];		//store cost and time of fastSchedule and cheapSchedule
//			
//			for(int di = 0; di<=(DF_END-DF_START)/DF_INCR; di++){	// deadline index
//				for(int si = 0; si <SIZES.length; si++){			// size index
//					int size = SIZES[si];
//					for(int fi = 0;fi<FILE_INDEX_MAX;fi++){			//workflow file index
//						String file = WORKFLOW_LOCATION + "\\" + workflow + "\\" + workflow + ".n." + size + "." + fi + ".dax";
//						test(file, di, fi, si, successResult, NCResult, refValues);
//					}
//				}
//			}
//			BufferedWriter bw = new BufferedWriter(new FileWriter(OUTPUT_LOCATION + "\\" + workflow + ".txt"));
//			bw.write("used methods: ");
//			for(Scheduler s:METHODS)
//				bw.write(s.getClass().getSimpleName()+"\t");
//			bw.write("\r\n\r\n");
//			printTo(bw, successResult, "success ratio");
//			printTo(bw, NCResult, "normalized cost");
//
//			bw.write("reference values (CF, MF, CC, MC)\r\n");
//			double divider = SIZES.length * FILE_INDEX_MAX * deadlineNum;
//			for(double refValue : refValues)
//				bw.write(refValue / divider + "\t");
//			bw.close();	
//		}
//	}
//	
//	private static void test(String file, int di, int fi, int si, double[][][] successResult,
//			double[][][] NCResult, double[] refValues){
//		Workflow wf = new Workflow(file);	
//		Benchmarks benSched = new Benchmarks(wf);
//		System.out.println("Benchmark-FastSchedule：" + benSched.getFastSchedule());
//		System.out.println("Benchmark-CheapSchedule：" + benSched.getCheapSchedule());
//		
//		double deadlineFactor = DF_START + DF_INCR * di; 
//		double deadline = benSched.getFastSchedule().calcMakespan() + (benSched.getCheapSchedule().calcMakespan()
//				- benSched.getFastSchedule().calcMakespan())* deadlineFactor;
//
//		for(int mi=0;mi<METHODS.length;mi++){		//method index
//			Scheduler method = METHODS[mi];
//			wf.setDeadline(deadline);	
//			System.out.println("The current algorithm: " + method.getClass().getCanonicalName());
//
//			Solution sol = method.schedule(wf);
//			if(sol == null)
//				continue;
//			int isSatisfied = sol.calcMakespan()<=deadline + E ? 1 : 0;
//			if(sol.validate(wf) == false)
//				throw new RuntimeException();
//			System.out.println(sol);
//			successResult[di][mi][fi + si*FILE_INDEX_MAX] += isSatisfied;
//			NCResult[di][mi][fi + si*FILE_INDEX_MAX] += sol.calcCost() / benSched.getCheapSchedule().calcCost();
//		}
//		refValues[0]+=benSched.getFastSchedule().calcCost();
//		refValues[1]+=benSched.getFastSchedule().calcMakespan();
//		refValues[2]+=benSched.getCheapSchedule().calcCost();
//		refValues[3]+=benSched.getCheapSchedule().calcMakespan();
//	}
//	
//	private static final java.text.DecimalFormat df = new java.text.DecimalFormat("0.000");
//	static {df.setRoundingMode(RoundingMode.HALF_UP); }
//	private static void printTo(BufferedWriter bw, double[][][] result, String resultName)throws Exception{
//		bw.write(resultName + "\r\n");
//		for(int di = 0;di<=(DF_END-DF_START)/DF_INCR;di++){
//			String text = df.format(DF_START + DF_INCR * di) + "\t";
//			for(int mi=0;mi<METHODS.length;mi++)
//				text += df.format(StatUtils.mean(result[di][mi])) + "\t";
//			bw.write(text + "\r\n");
//			bw.flush();
//		}
//		bw.write("\r\n\r\n\r\n");
//	}
//	
//
//}





//package cloud.workflowScheduling;
//
//import java.io.*;
//import java.math.*;
//import org.apache.commons.math3.stat.*;
//
//import cloud.workflowScheduling.methods.*;
//import cloud.workflowScheduling.setting.*;
//
//public class Evaluate {
//    public static final double E = 0.0000001; 
//    
//    // 截止期因子设置
//    private static final double DF_START = 0.01, DF_INCR = 0.01, DF_END=0.1;    
//    private static final int FILE_INDEX_MAX = 5; // 每个规模测5个文件
//    private static final int[] SIZES = { 100, 500, 1000 }; // 3种规模
//    
//    private static final Scheduler[] METHODS = {
//            new ICPCP(),
//            new ProLiS(1.5),
//            new LACO(),
//            new DBACO(),
//            new SRS_ACO_Adaptive()
//    };
//    
//    private static final String[] WORKFLOWS = { "GENOME", "CYBERSHAKE", "LIGO", "MONTAGE"};
//    
//    static final String WORKFLOW_LOCATION = "E:\\dax";
//    static final String OUTPUT_LOCATION = "E:\\output\\output2";
//    
//    public static void main(String[] args) {
//        // 0. 自动创建输出目录（防止报错）
//        File outputDir = new File(OUTPUT_LOCATION);
//        if (!outputDir.exists()) {
//            outputDir.mkdirs();
//        }
//
//        int deadlineNum = (int)((DF_END-DF_START)/DF_INCR + 1);
//        
//        for(String workflow : WORKFLOWS){
//            System.out.println("正在处理工作流: " + workflow);
//            
//            // 数据结构初始化
//            double[][][] successResult = new double[deadlineNum][METHODS.length][FILE_INDEX_MAX * SIZES.length];
//            double[][][] NCResult = new double[deadlineNum][METHODS.length][FILE_INDEX_MAX * SIZES.length]; 
//            
//            // 【修改点1】refValues 改为二维数组，分别存储每个规模(Size)的基准值
//            // refValues[si][0~3] 分别存 CF, MF, CC, MC
//            double[][] refValues = new double[SIZES.length][4];      
//            
//            // 1. 执行测试循环（收集所有数据）
//            for(int di = 0; di <= (DF_END-DF_START)/DF_INCR; di++){   // deadline index
//                for(int si = 0; si < SIZES.length; si++){             // size index
//                    int size = SIZES[si];
//                    for(int fi = 0; fi < FILE_INDEX_MAX; fi++){       // file index
//                        String file = WORKFLOW_LOCATION + "\\" + workflow + "\\" + workflow + ".n." + size + "." + fi + ".dax";
//                        
//                        // 简单的文件存在性检查
//                        if(!new File(file).exists()) {
//                            System.err.println("文件不存在: " + file);
//                            continue;
//                        }
//                        
//                        // 传入 si 以便正确记录 refValues
//                        test(file, di, fi, si, successResult, NCResult, refValues);
//                    }
//                }
//            }
//            
//            // 2. 数据输出循环（按规模分别生成文件）
//            for (int si = 0; si < SIZES.length; si++) {
//                int currentSize = SIZES[si];
//                // 【修改点2】生成文件名：工作流-规模.txt (例如 GENOME-100.txt)
//                String fileName = OUTPUT_LOCATION + "\\" + workflow + "-" + currentSize + ".txt";
//                
//                try (BufferedWriter bw = new BufferedWriter(new FileWriter(fileName))) {
//                    bw.write("Workflow: " + workflow + ", Size: " + currentSize + "\r\n");
//                    bw.write("used methods: ");
//                    for(Scheduler s : METHODS)
//                        bw.write(s.getClass().getSimpleName() + "\t");
//                    bw.write("\r\n\r\n");
//                    
//                    // 调用修改后的 printTo，传入当前规模索引 si
//                    printTo(bw, successResult, "success ratio", si);
//                    printTo(bw, NCResult, "normalized cost", si);
//
//                    bw.write("reference values (CF, MF, CC, MC)\r\n");
//                    
//                    // 计算基准值的平均数
//                    // divider = 文件数(5) * 截止期个数(10)
//                    double divider = FILE_INDEX_MAX * deadlineNum;
//                    for(double refValue : refValues[si]) {
//                        bw.write(df.format(refValue / divider) + "\t");
//                    }
//                    System.out.println("生成文件: " + fileName);
//                    
//                } catch (IOException e) {
//                    e.printStackTrace();
//                }
//            }
//        }
//        System.out.println("所有测试完成！");
//    }
//    
//    private static void test(String file, int di, int fi, int si, double[][][] successResult,
//            double[][][] NCResult, double[][] refValues){ // 注意参数变为 double[][] refValues
//        Workflow wf = new Workflow(file);   
//        Benchmarks benSched = new Benchmarks(wf);
//        // System.out.println("Benchmark-FastSchedule：" + benSched.getFastSchedule());
//        
//        double deadlineFactor = DF_START + DF_INCR * di; 
//        double deadline = benSched.getFastSchedule().calcMakespan() + (benSched.getCheapSchedule().calcMakespan()
//                - benSched.getFastSchedule().calcMakespan())* deadlineFactor;
//
//        for(int mi=0; mi<METHODS.length; mi++){     //method index
//            Scheduler method = METHODS[mi];
//            wf.setDeadline(deadline);   
//            // System.out.println("Algorithm: " + method.getClass().getSimpleName());
//
//            Solution sol = method.schedule(wf);
//            if(sol == null) continue;
//            
//            int isSatisfied = sol.calcMakespan() <= deadline + E ? 1 : 0;
//            if(sol.validate(wf) == false)
//                throw new RuntimeException("Validation failed");
//            
//            // 存储结果
//            successResult[di][mi][fi + si*FILE_INDEX_MAX] += isSatisfied;
//            NCResult[di][mi][fi + si*FILE_INDEX_MAX] += sol.calcCost() / benSched.getCheapSchedule().calcCost();
//        }
//        
//        // 【修改点3】累加基准值到对应的规模数组中 (refValues[si])
//        refValues[si][0] += benSched.getFastSchedule().calcCost();
//        refValues[si][1] += benSched.getFastSchedule().calcMakespan();
//        refValues[si][2] += benSched.getCheapSchedule().calcCost();
//        refValues[si][3] += benSched.getCheapSchedule().calcMakespan();
//    }
//    
//    private static final java.text.DecimalFormat df = new java.text.DecimalFormat("0.000");
//    static {df.setRoundingMode(RoundingMode.HALF_UP); }
//    
//    // 【修改点4】重写 printTo，接收 sizeIndex (si) 参数
//    private static void printTo(BufferedWriter bw, double[][][] result, String resultName, int si) throws IOException {
//        bw.write(resultName + "\r\n");
//        
//        // 计算当前规模在数组中的起始位置和长度
//        int start = si * FILE_INDEX_MAX;
//        int length = FILE_INDEX_MAX; // 取 5 个文件
//        
//        for(int di = 0; di <= (DF_END-DF_START)/DF_INCR; di++){
//            String text = df.format(DF_START + DF_INCR * di) + "\t";
//            for(int mi = 0; mi < METHODS.length; mi++) {
//                // 只计算当前规模下 5 个文件的平均值
//                double mean = StatUtils.mean(result[di][mi], start, length);
//                text += df.format(mean) + "\t";
//            }
//            bw.write(text + "\r\n");
//        }
//        bw.write("\r\n\r\n");
//    }
//}