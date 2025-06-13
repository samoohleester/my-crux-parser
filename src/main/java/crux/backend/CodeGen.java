package crux.backend;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Stack;

import crux.ast.SymbolTable.Symbol;
import crux.ir.BooleanConstant;
import crux.ir.Function;
import crux.ir.GlobalDecl;
import crux.ir.Instruction;
import crux.ir.IntegerConstant;
import crux.ir.LocalVar;
import crux.ir.Program;
import crux.ir.Value;
import crux.ir.Variable;
import crux.ir.insts.AddressAt;
import crux.ir.insts.BinaryOperator;
import crux.ir.insts.CallInst;
import crux.ir.insts.CompareInst;
import crux.ir.insts.CopyInst;
import crux.ir.insts.InstVisitor;
import crux.ir.insts.JumpInst;
import crux.ir.insts.LoadInst;
import crux.ir.insts.NopInst;
import crux.ir.insts.ReturnInst;
import crux.ir.insts.StoreInst;
import crux.ir.insts.UnaryNotInst;
import crux.printing.IRValueFormatter;

/**
 * Convert the CFG into Assembly Instructions
 */
public final class CodeGen extends InstVisitor {
  private final IRValueFormatter irFormat = new IRValueFormatter();
  private final boolean isMacOS = false;

  private final String[] callingRegs = {"rdi", "rsi", "rdx", "rcx", "r8", "r9"};
  private final Program p;
  private final CodePrinter out;

  public CodeGen(Program p) {
    this.p = p;
    out = new CodePrinter("a.s");
  }

  /**
   * It should allocate space for globals call genCode for each Function
   */
  public void genCode() {
    for (Iterator<GlobalDecl> it = p.getGlobals(); it.hasNext();) {
      GlobalDecl global = it.next();
      String varName = global.getSymbol().getName();
      long size = global.getNumElement().getValue() * 8;
      out.printCode(".comm " + varName + ", " + size + ", 8");
    }

    int[] count = new int[]{0};
    for (Iterator<Function> it = p.getFunctions(); it.hasNext();) {
      Function func = it.next();
      genCode(func, count);
    }

    out.close();
  }

  private String getSymbol(Symbol var) {
    if (isMacOS)
      return "_" + var.getName();
    else
      return var.getName();
  }

  /**
   * It should generate code for function, use count as an int reference
   */
  private void genCode(Function f, int[] count) {

    currLabelMap = f.assignLabels(count);
    resetVarIndexMap();

    out.printLabel(".globl " + f.getName());
    out.printLabel(f.getName() + ":");

    int numVars = f.getArguments().size() + f.getNumTempVars();

    // 16 byte align check
    int stackSlots = numVars;
    if (stackSlots % 2 == 1) {
      stackSlots++;
    }

    // prologue
    out.printCode("enter $" + (8 * stackSlots) + ", $0");

    // args -> local stack
    List<LocalVar> args = f.getArguments();
    for (int i = 0; i < args.size(); i++) {
      if (i < callingRegs.length) {
        moveRegToVar(callingRegs[i], args.get(i));
      } else {
        int offset = 16 + (i - 6) * 8;
        out.printCode("movq " + offset + "(%rbp), %r10");
        moveRegToVar("r10", args.get(i));
      }
    }

    outputCode(f);
  }

  private HashMap<Instruction, String> currLabelMap;
  private Function currFunc;

  private void outputCode(Function f) {
    currFunc = f;
    Stack<Instruction> tovisit = new Stack<>();
    HashSet<Instruction> discovered = new HashSet<>();
    if (f.getStart() != null)
      tovisit.push(f.getStart());
    else
      processReturn(null);
    while (!tovisit.isEmpty()) {
      Instruction inst = tovisit.pop();
      if (currLabelMap.containsKey(inst)) {
        out.printLabel(currLabelMap.get(inst) + ":");
      }
      // Generate code for this instruction
      inst.accept(this);

      // Visit next instructions
      Instruction first = inst.getNext(0);
      Instruction second = inst.getNext(1);

      if (second != null && !discovered.contains(second)) {
        tovisit.push(second);
        discovered.add(second);
      }
      if (first != null && !discovered.contains(first)) {
        tovisit.push(first);
        discovered.add(first);
      } else if (first != null) {
        // Handle merge point
        if (tovisit.isEmpty() || first != tovisit.peek())
          out.printCode("jmp " + currLabelMap.get(first));
      } else {
        processReturn(null);
      }
    }
  }

  private HashMap<Variable, Integer> varIndexMap = new HashMap<>();
  private int varIndex = 0;

  private void resetVarIndexMap() {
    varIndexMap.clear();
    varIndex = 0;
  }

  private int getNumVars() {
    return varIndex;
  }

  private int getVariableIndex(Variable v) {
    if (!varIndexMap.containsKey(v)) {
      varIndexMap.put(v, ++varIndex);
    }
    return varIndexMap.get(v);
  }

  private String getVariableExpression(Variable v) {
    int offset = -8 * getVariableIndex(v);
    return offset + "(%rbp)";
  }

  private void moveVarToReg(Variable v, String reg) {
    out.printCode("movq " + getVariableExpression(v) + ", %" + reg);
  }

  private void moveIntToReg(Long v, String reg) {
    out.printCode("movq $" + v + ", %" + reg);
  }

  private void moveIntToReg(Integer v, String reg) {
    out.printCode("movq $" + v + ", %" + reg);
  }

  private void moveRegToVar(String reg, Variable v) {
    out.printCode("movq %" + reg + ", " + getVariableExpression(v));
  }

  private void processReturn(LocalVar var) {
    moveVarToReg(var, "rax");
    out.printCode("leave");
    out.printCode("ret");
  }

  public void visit(AddressAt i) {
    printInstructionInfo(i);
    if (i.getOffset() == null) {
      out.printCode("movq " + i.getBase().getName() + "@GOTPCREL(%rip), %r11");
      moveRegToVar("r11", i.getDst());
    } else {
      moveVarToReg(i.getOffset(), "r11");
      out.printCode("movq $8, %r10");
      out.printCode("imul %r10, %r11");
      out.printCode("movq " + i.getBase().getName() + "@GOTPCREL(%rip), %r10");
      out.printCode("addq %r10, %r11");
      moveRegToVar("r11", i.getDst());
    }
  }

  public void visit(BinaryOperator i) {
    printInstructionInfo(i);
    moveVarToReg(i.getLeftOperand(), "r10");
    switch (i.getOperator()) {
      case Add:
        out.printCode("addq " + getVariableExpression(i.getRightOperand()) + ", %r10");
        break;
      case Sub:
        out.printCode("subq " + getVariableExpression(i.getRightOperand()) + ", %r10");
        break;
      case Mul:
        out.printCode("imulq " + getVariableExpression(i.getRightOperand()) + ", %r10");
        break;
      case Div:
        moveVarToReg(i.getLeftOperand(), "rax");
        out.printCode("cqto");
        out.printCode("idivq " + getVariableExpression(i.getRightOperand()));
        out.printCode("movq %rax, %r10");
        break;
    }

    moveRegToVar("r10", i.getDst());
  }

  public void visit(CompareInst i) {
    printInstructionInfo(i);
    out.printCode("movq $0, %rax");
    out.printCode("movq $1, %r10");
    moveVarToReg(i.getLeftOperand(), "r11");

    out.printCode("cmpq " + getVariableExpression(i.getRightOperand()) + ", %r11");

    switch (i.getPredicate()) {
      case GE:
        out.printCode("cmovge %r10, %rax");
        break;
      case GT:
        out.printCode("cmovg %r10, %rax");
        break;
      case LE:
        out.printCode("cmovle %r10, %rax");
        break;
      case LT:
        out.printCode("cmovl %r10, %rax");
        break;
      case EQ:
        out.printCode("cmove %r10, %rax");
        break;
      case NE:
        out.printCode("cmovne %r10, %rax");
        break;
    }

    moveRegToVar("rax", i.getDst());
  }

  public void visit(CopyInst i) {
    printInstructionInfo(i);
    Value src = i.getSrcValue();

    if (src instanceof IntegerConstant) {
      IntegerConstant intConst = (IntegerConstant) src;
      moveIntToReg(intConst.getValue(), "r10");
      moveRegToVar("r10", i.getDstVar());
    } else if (src instanceof BooleanConstant) {
      BooleanConstant boolConst = (BooleanConstant) src;
      int b = boolConst.getValue() ? 1 : 0;
      moveIntToReg(b, "r10");
      moveRegToVar("r10", i.getDstVar());
    } else if (src instanceof LocalVar) {
      moveVarToReg((LocalVar) src, "r10");
      moveRegToVar("r10", i.getDstVar());
    }
  }

  public void visit(JumpInst i) {
    printInstructionInfo(i);
    moveVarToReg(i.getPredicate(), "r10");
    out.printCode("cmpq $1, %r10");

    Instruction trueBranch = i.getNext(1);
    if (trueBranch != null && currLabelMap.containsKey(trueBranch)) {
      out.printCode("je " + currLabelMap.get(trueBranch));
    }
  }

  public void visit(LoadInst i) {
    printInstructionInfo(i);
    moveVarToReg(i.getSrcAddress(), "r11");
    out.printCode("movq (%r11), %r10");
    moveRegToVar("r10", i.getDst());
  }

  public void visit(NopInst i) {
    printInstructionInfo(i);
  }

  public void visit(StoreInst i) {
    printInstructionInfo(i);
    moveVarToReg(i.getSrcValue(), "r10");
    moveVarToReg(i.getDestAddress(), "r11");
    out.printCode("movq %r10, (%r11)");
  }

  public void visit(ReturnInst i) {
    printInstructionInfo(i);
    if (i.getReturnValue() != null) {
      processReturn(i.getReturnValue());
    } else {
      processReturn(null);
    }
  }

  public void visit(CallInst i) {
    printInstructionInfo(i);
    List<LocalVar> params = i.getParams();

    // arguments more than 6th ( must reverse !!)
    for (int idx = params.size() - 1; idx >= 6; idx--) {
      moveVarToReg(params.get(idx), "r10");
      out.printCode("pushq %r10");
    }

    // first 6 arguments to calling registers
    for (int idx = 0; idx < params.size() && idx < callingRegs.length; idx++) {
      moveVarToReg(params.get(idx), callingRegs[idx]);
    }

    out.printCode("call " + getSymbol(i.getCallee()));

    if (params.size() > 6) {
      int stackArgs = params.size() - 6;
      out.printCode("addq $" + (stackArgs * 8) + ", %rsp");
    }

    if (i.getDst() != null) {
      moveRegToVar("rax", i.getDst());
    }
  }

  public void visit(UnaryNotInst i) {
    printInstructionInfo(i);
    moveVarToReg(i.getInner(), "r10");
    out.printCode("xorq $1, %r10");
    moveRegToVar("r10", i.getDst());
  }

  private void printInstructionInfo(Instruction i) {
    var info = String.format("/* %s */", i.format(irFormat));
    out.printCode(info);
  }
}