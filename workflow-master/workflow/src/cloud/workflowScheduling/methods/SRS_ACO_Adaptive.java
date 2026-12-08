
//自适应网络刚性感知的蚁群调度算法
package cloud.workflowScheduling.methods;

import java.util.*;
import cloud.workflowScheduling.*;
import cloud.workflowScheduling.setting.*;

/**
 * SRS-ACO Adaptive V2 (Final Optimized)

 */
public class SRS_ACO_Adaptive implements Scheduler {

    // --- ACO 参数 ---
    private static final int NO_OF_ANTS = 15;
    private static final int MAX_ITERATIONS = 50;
    private static final double ALPHA = 1.0;
    private static final double BETA_BASE = 3.0;
    private static final double RHO = 0.1;
    private static final double RHO_PENALTY = 0.2;
    private static final double Q = 500.0;

    private Workflow wf;
    private Map<Integer, Double> srsSubDeadlines;
    private double[][] pheromone;
    private double lambda; // 自适应因子

    @Override
    public Solution schedule(Workflow wf) {
        this.wf = wf;
        this.srsSubDeadlines = new HashMap<>();
        
        // 1. 预处理
        initSRSParams();
        initPheromones();

        Solution globalBest = null;

        // 种子注入 (ProLiS)
        Solution seed = new ProLiS_SRS(2.0).schedule(wf);
        if (seed.validate(wf) && seed.calcMakespan() <= wf.getDeadline() + Evaluate.E) {
            globalBest = seed;
            updatePheromones(Collections.emptyList(), seed);
        }

        // 2. 迭代
        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            List<Ant> ants = new ArrayList<>();
            Solution iterBest = null;

            for (int k = 0; k < NO_OF_ANTS; k++) {
                Ant ant = new Ant();
                Solution sol = ant.constructSolution();
                ants.add(ant);

                if (sol.calcMakespan() <= wf.getDeadline() + Evaluate.E) {
                    if (iterBest == null || sol.calcCost() < iterBest.calcCost()) {
                        iterBest = sol;
                    }
                    if (globalBest == null || sol.calcCost() < globalBest.calcCost()) {
                        globalBest = sol;
                    }
                }
            }

            updatePheromones(ants, iterBest != null ? iterBest : globalBest);
            
            if (iterBest == null) {
                evaporateGlobal(0.2); 
            }
        }

        if (globalBest == null) {
            System.out.println("ACO failed, returning seed.");
            return seed;
        }
        return globalBest;
    }

   
    private void initSRSParams() {
        wf.calcPURank(2.0);
        double cpLength = wf.get(0).getpURank();
        double ratio = wf.getDeadline() / cpLength;

        double ccr = calculateCCR(wf);

    
        if (ccr >= 0.5) {
            lambda = 1.0; // 数据密集型：全开
        } else if (ccr <= 0.1) {
            lambda = 0.0; // 计算密集型：关闭
        } else {
            lambda = (ccr - 0.1) / 0.4; // 中间过渡
        }

        for (Task task : wf) {
            double naturalFinish = cpLength - task.getpURank() + task.getTaskSize() / VM.SPEEDS[VM.FASTEST];
            double subDeadline = naturalFinish * ratio;

            double maxNetwork = 0;
            for (Edge e : task.getOutEdges()) {
                maxNetwork = Math.max(maxNetwork, e.getDataSize() / VM.NETWORK_SPEED);
            }

            if (ratio > 1.0) {
                double fakeSlack = maxNetwork * (ratio - 1.0);
                subDeadline -= fakeSlack * lambda; 
            }
            
            srsSubDeadlines.put(task.getId(), Math.min(subDeadline, wf.getDeadline()));
        }
    }

    private double calculateCCR(Workflow wf) {
        double totalTransfer = 0;
        double totalExec = 0;
        double avgSpeed = 0;
        for(double s : VM.SPEEDS) avgSpeed += s;
        avgSpeed /= VM.SPEEDS.length;

        for (Task t : wf) {
            if (t.getName().equals("entry") || t.getName().equals("exit")) continue;
            totalExec += t.getTaskSize() / avgSpeed;
            for (Edge e : t.getOutEdges()) totalTransfer += e.getDataSize() / VM.NETWORK_SPEED;
        }
        if (totalExec == 0) return 1.0;
        return totalTransfer / totalExec;
    }
    /**
     * 初始化信息素矩阵
  
     */
    private void initPheromones() {
        pheromone = new double[wf.size()][VM.TYPE_NO];
        for (int i = 0; i < wf.size(); i++) Arrays.fill(pheromone[i], 1.0);
    }
    /**
     
    
     */
    private void updatePheromones(List<Ant> ants, Solution best) {
    	 
        evaporateGlobal(RHO);
    
        if (best != null) {
        	
            double reward = Q / best.calcCost();
       
            for (Map.Entry<Task, Allocation> e : best.getRevMapping().entrySet()) {
            	
                if (e.getValue().getVM() != null)
                    pheromone[e.getKey().getId()][e.getValue().getVM().getType()] += reward;
            }
        }
       
        for (Ant ant : ants) {
        	
            if (ant.solution.calcMakespan() > wf.getDeadline()) {
            	
                for (Map.Entry<Task, Allocation> e : ant.solution.getRevMapping().entrySet()) {
                    Task t = e.getKey();
                    
                    if (e.getValue().getFinishTime() > srsSubDeadlines.get(t.getId())) {
                        pheromone[t.getId()][e.getValue().getVM().getType()] *= (1.0 - RHO_PENALTY);
                    }
                }
            }
        }
    }
    /**

     */
    private void evaporateGlobal(double rate) {
        for(int i=0; i<wf.size(); i++)
            for(int j=0; j<VM.TYPE_NO; j++)
                pheromone[i][j] *= (1.0 - rate);
    }
   
    private class Ant {
        Solution solution = new Solution();
       
        public Solution constructSolution() {
            List<Task> sortedTasks = new ArrayList<>(wf);
            Collections.sort(sortedTasks, new Task.PURankComparator());
            Collections.reverse(sortedTasks);

            for (Task task : sortedTasks) {
                if ("entry".equals(task.getName())) {
                    solution.addTaskToVM(new VM(VM.SLOWEST), task, 0, true);
                    continue;
                }
                if ("exit".equals(task.getName())) {
                    finalizeExit(task);
                    continue;
                }
                selectVM(task);
            }
            return solution;
        }
       
        private void finalizeExit(Task task) {
             double maxFinish = 0;
             for(Edge in : task.getInEdges()) {
                 Allocation a = solution.getRevMapping().get(in.getSource());
                 if(a != null) maxFinish = Math.max(maxFinish, a.getFinishTime());
             }
             solution.addTaskToVM(new VM(VM.FASTEST), task, maxFinish, true);
        }
     
        private void selectVM(Task task) {
            List<Candidate> candidates = getCandidates(task);
            
            double estFast = solution.calcEST(task, null);
            double limit = srsSubDeadlines.get(task.getId());
            double execFast = task.getTaskSize() / VM.SPEEDS[VM.FASTEST];
            
            double mu = 0.0;
            if (limit - estFast <= 0) mu = 1.0; 
            else mu = execFast / (limit - estFast);
            mu = Math.max(0, Math.min(1, mu));

            double betaTime = BETA_BASE * Math.pow(1 + mu, 3); 
            double betaCost = BETA_BASE * Math.pow(1 - mu, 2);

           
            if (lambda >= 0.9 && mu < 0.6) {
                betaTime *= 2.0; 
            }

            double sumProb = 0.0;

            for (Candidate c : candidates) {
                double finish = c.finishTime;
                
                
                double etaCost = (c.addedCost <= 0.001) ? 1000.0 : (1.0 / (c.addedCost + 0.01));
                double etaTime = 1.0 / (finish + 0.0001);

               
                double localityBonus = 1.0;
                if (c.isParentVM) {
                    localityBonus = (lambda >= 0.9) ? 10.0 : 2.0;
                }

                double tau = pheromone[task.getId()][c.vm.getType()];

                c.prob = Math.pow(tau, ALPHA) 
                       * Math.pow(etaTime, betaTime) 
                       * Math.pow(etaCost, betaCost) 
                       * localityBonus;

               
                if (finish > limit + Evaluate.E) {
                    if (lambda >= 0.9) {
                        c.prob = 0; 
                    } else {
                        c.prob *= 0.01; 
                    }
                }

                sumProb += c.prob;
            }

            Candidate selected = null;
            if (sumProb <= 1e-9) {
                selected = candidates.stream().min(Comparator.comparingDouble(x -> x.finishTime)).orElse(candidates.get(0));
            } else {
                double r = Math.random() * sumProb;
                double p = 0;
                for (Candidate c : candidates) {
                    p += c.prob;
                    if (r <= p) { selected = c; break; }
                }
                if (selected == null) selected = candidates.get(candidates.size()-1);
            }
            solution.addTaskToVM(selected.vm, task, selected.est, true);
        }
       
        private List<Candidate> getCandidates(Task task) {
            List<Candidate> list = new ArrayList<>();
            Set<VM> checked = new HashSet<>();

            // 1. 父节点 VM (最重要的候选)
            for (Edge in : task.getInEdges()) {
                Allocation pAlloc = solution.getRevMapping().get(in.getSource());
                if (pAlloc != null && pAlloc.getVM() != null) {
                    VM pVM = pAlloc.getVM();
                    if (!checked.contains(pVM)) {
                        evaluateAndAdd(list, task, pVM, false, true);
                        checked.add(pVM);
                    }
                }
            }
            // 2. 现有 VM (前10个或快的)
            int count = 0;
            for (VM vm : solution.keySet()) {
                if (!checked.contains(vm)) {
                    if (count < 10 || vm.getType() >= VM.FASTEST - 2) { 
                        evaluateAndAdd(list, task, vm, false, false);
                        checked.add(vm);
                        count++;
                    }
                }
            }
            // 3. 新 VM
            for (int type = 0; type < VM.TYPE_NO; type++) {
                evaluateAndAdd(list, task, new VM(type), true, false);
            }
            return list;
        }
    
        
        private void evaluateAndAdd(List<Candidate> list, Task task, VM vm, boolean isNew, boolean isParent) {
            double est = solution.calcEST(task, vm);
            double exec = task.getTaskSize() / vm.getSpeed();
            double finish = est + exec;
            double addedCost = 0;
            if (isNew) {
                addedCost = vm.getUnitCost();
            } else {
                double oldEnd = solution.getVMLeaseEndTime(vm);
                double oldCost = solution.calcVMCost(vm);
            
                double newEnd = Math.max(oldEnd, finish);
                double start = solution.getVMLeaseStartTime(vm); 
                double newCost = Math.ceil((newEnd - start) / VM.INTERVAL) * vm.getUnitCost();
            
                addedCost = Math.max(0, newCost - oldCost);
            }
            list.add(new Candidate(vm, isNew, isParent, est, finish, addedCost));
        }
    }
   
    private class Candidate {
        VM vm;
        boolean isNew;
        boolean isParentVM;
        double est;
        double finishTime;
        double addedCost;
        double prob;
       
        public Candidate(VM vm, boolean isNew, boolean isParent, double est, double finish, double cost) {
            this.vm = vm;
            this.isNew = isNew;
            this.isParentVM = isParent;
            this.est = est;
            this.finishTime = finish;
            this.addedCost = cost;
        }
    }
}