package crux.ir;

import crux.ast.SymbolTable.Symbol;
import crux.ast.*;
import crux.ast.traversal.NodeVisitor;
import crux.ast.types.*;
import crux.ir.insts.*;
//import jdk.dynalink.Operation;

import java.sql.Array;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;


class InstPair {
  private Instruction start;
  private Instruction end;
  private Value value;

  InstPair(Instruction start, Instruction end, Value value){
    this.start = start; // First instruction
    this.end = end; // Last instruction
    // Result of computation; necessary to propagate upward of AST
    // eg. Assignment = OpExpr; Assign needs OpExpr result
    this.value = value;
  }

  // Only one instruction
  InstPair(Instruction start, Value value){
    this.start = start;
//    this.end = new NopInst();
    this.end = start;
    this.value = value;
  }

  // No instruction
  InstPair(Value value){
    this.start = new NopInst();
    this.end = this.start;
    this.value = value;
  }

  // Node not expression, so no value
  InstPair(Instruction start, Instruction end){
    this.start = start;
    this.end = end;
    this.value = null;
  }

  public Instruction getStart(){return start;}
  public Instruction getEnd(){return end;}
  public Value getValue(){return value;}
}


/**
 * Convert AST to IR and build the CFG
 */
public final class ASTLower implements NodeVisitor<InstPair> {
  private Program mCurrentProgram = null;
  private Function mCurrentFunction = null;

  private Map<Symbol, LocalVar> mCurrentLocalVarMap = null;
  private List<Instruction> loopExitStack = new ArrayList<>();
  private List<Instruction> loopHeadStack = new ArrayList<>();

  /**
   * A constructor to initialize member variables
   */
  public ASTLower() {}

  public Program lower(DeclList ast) {
    visit(ast);
    return mCurrentProgram;
  }

  @Override
  public InstPair visit(DeclList declList) {
    // mCurrentProgram - updated when visiting declarationList
    // mCurrentFunction - updated when function is defined / CFG is constructed
    // mCurrentLocalVarMap - keeps track of local variable in the current function
    mCurrentProgram = new Program();
    for (Node node : declList.getChildren()){
      if (!(node instanceof Declaration)) {continue;}

      Declaration decl = (Declaration) node;
      decl.accept(this);
    }
    return null;
  }

  /**
   * This visitor should create a Function instance for the functionDefinition node, add parameters
   * to the localVarMap, add the function to the program, and init the function start Instruction.
   */
  @Override
  public InstPair visit(FuncDef funcDef) {
    Symbol symbol = funcDef.getSymbol();
    mCurrentFunction = new Function(symbol.getName(), (FuncType) symbol.getType());
    mCurrentLocalVarMap = new HashMap<Symbol, LocalVar>();

    List<LocalVar> argList = new ArrayList<>();
    List<Symbol> paramList = funcDef.getParameters();
    if (!paramList.isEmpty()) {
      for (Symbol param : paramList) {
        if (param.getType() != null) {
          LocalVar paramVar = mCurrentFunction.getTempVar(param.getType());
          argList.add(paramVar);
          mCurrentLocalVarMap.put(param, paramVar);
        }
      }
    }
    mCurrentFunction.setArguments(argList);
    mCurrentProgram.addFunction(mCurrentFunction);
    InstPair body = funcDef.getStatements().accept(this);

    mCurrentFunction.setStart(body.getStart());

    mCurrentFunction = null;
    mCurrentLocalVarMap = null;
    return null;
  }

  @Override
  public InstPair visit(StatementList statementList) {
    Instruction start = new NopInst();
    Instruction current = start;
    for (Node n : statementList.getChildren()){
      Statement statement = (Statement) n;
      InstPair statementIP = statement.accept(this);
//      if (!(statementIP.getStart() instanceof NopInst)){
      addEdge(current, statementIP.getStart());
      current = statementIP.getEnd();
//      }

    }
//    if (current == start) {
//      return new InstPair(start, new NopInst());
//    }
    return new InstPair(start, current);

  }

  /**
   * Declarations, could be either local or Global
   */
  @Override
  public InstPair visit(VarDecl varDecl) {
    Symbol symbol = varDecl.getSymbol();
    Type type = symbol.getType();

    if (mCurrentFunction == null){
      IntegerConstant numElements = IntegerConstant.get(mCurrentProgram, 1);
      GlobalDecl newGlobal = new GlobalDecl(symbol, numElements);
      mCurrentProgram.addGlobalVar(newGlobal);
    } else {
      LocalVar localVar = mCurrentFunction.getTempVar(type);

      mCurrentLocalVarMap.put(symbol, localVar);
    }
    NopInst nop = new NopInst();
    return new InstPair(nop, nop);
  }

  private long getArrayTotalExtent(Type type) {
    if (type.getClass() != ArrayType.class)
      return 1;
    var arrayType = (ArrayType) type;
    long total = 1;
    if (arrayType.getBase().getClass() == ArrayType.class) {
      // Recursively visit
      total = getArrayTotalExtent(arrayType.getBase());
    }
    return total * arrayType.getExtent();
  }

  /**
   * Create a declaration for array and connected it to the CFG
   */
  @Override
  public InstPair visit(ArrayDecl arrayDecl) {
    Symbol symbol = arrayDecl.getSymbol();
    ArrayType arrayType = (ArrayType)symbol.getType();
//    System.out.println("inside decl: " + arrayType.toString());
    long totalElements = getArrayTotalExtent(arrayType);

    if (mCurrentFunction == null){
      IntegerConstant numElements = IntegerConstant.get(mCurrentProgram, totalElements);
      GlobalDecl globalDecl = new GlobalDecl(symbol, numElements);
      mCurrentProgram.addGlobalVar(globalDecl);
    }

    return new InstPair(new NopInst(), new NopInst());
  }

  /**
   * Helper function to add edges
   */
  private void addEdge(Instruction src, Instruction dst) {
    if (src != null) {
      src.setNext(0, dst);
    }
  }

  /**
   * Helper function to add Jump edges
   */
  private void addJumpEdge(Instruction src, Instruction dst) {
    src.setNext(1, dst);
  }

  /**
   * LookUp the name in the map(s). For globals, we should do a load to get the value to load into a
   * LocalVar.
   */
  @Override
  public InstPair visit(VarAccess name) {
    Symbol varSym = name.getSymbol();

    // Local
    if (mCurrentLocalVarMap.containsKey(varSym)){
      NopInst nop = new NopInst();
      return new InstPair(nop, nop, mCurrentLocalVarMap.get(varSym));
    }

    // Global
    LocalVar tempVar = mCurrentFunction.getTempVar(varSym.getType());
    AddressVar addressVar = mCurrentFunction.getTempAddressVar(varSym.getType());

    // Create instructions
    AddressAt addressAt = new AddressAt(addressVar, varSym);
    LoadInst loadInst = new LoadInst(tempVar, addressVar);

    addEdge(addressAt, loadInst);
    return new InstPair(addressAt, loadInst, tempVar);
  }

  /**
   * If the location is a VarAccess to a LocalVar, copy the value to it. If the location is a
   * VarAccess to a global, store the value. If the location is ArrayAccess, store the value.
   */
  @Override
  public InstPair visit(Assignment assignment) {
    Instruction firstInst = new NopInst();
    Instruction lastInst = firstInst;

    LocalVar indexVar = null;
    Symbol arraySymbol = null;

    if (assignment.getLocation() instanceof ArrayAccess){
      ArrayAccess arrayAccess = (ArrayAccess) assignment.getLocation();
      arraySymbol = arrayAccess.getBase();

      InstPair indexIP = arrayAccess.getIndex().accept(this);
      indexVar = (LocalVar) indexIP.getValue();

      addEdge(lastInst, indexIP.getStart());
      lastInst = indexIP.getEnd();
    }

    InstPair rhsIP = assignment.getValue().accept(this);
    LocalVar rhsValue = (LocalVar) rhsIP.getValue();

    addEdge(lastInst, rhsIP.getStart());
    lastInst = rhsIP.getEnd();

    Instruction assignInst;

    if (assignment.getLocation() instanceof ArrayAccess){
      ArrayType arrayType = (ArrayType) arraySymbol.getType();
      Type elementType = arrayType.getBase();
      AddressVar arrayAddr = mCurrentFunction.getTempAddressVar(elementType);

      AddressAt addressAt = new AddressAt(arrayAddr, arraySymbol, indexVar);
      assignInst = new StoreInst(rhsValue, arrayAddr);

      addEdge(lastInst, addressAt);
      addEdge(addressAt, assignInst);

      lastInst = assignInst;


    } else if (assignment.getLocation() instanceof VarAccess){
      VarAccess varAccess = (VarAccess) assignment.getLocation();
      Symbol varSym = varAccess.getSymbol();
      if (mCurrentLocalVarMap.containsKey(varSym)){
        LocalVar lhsVar = mCurrentLocalVarMap.get(varSym);
        assignInst = new CopyInst(lhsVar, rhsValue);
        addEdge(lastInst, assignInst);
        lastInst = assignInst;
      } else {
        AddressVar globalAddr = mCurrentFunction.getTempAddressVar(varSym.getType());
        AddressAt addressAt = new AddressAt(globalAddr, varSym);
        assignInst = new StoreInst(rhsValue, globalAddr);

        addEdge(lastInst, addressAt);
        addEdge(addressAt, assignInst);
        lastInst = assignInst;
      }
    }
    return new InstPair(firstInst, lastInst);
  }

  /**
   * Lower a Call.
   */
  @Override
  public InstPair visit(FuncCall funcCall) {
    List<LocalVar> paramVars = new ArrayList<>();
    Instruction firstInst = new NopInst();
    Instruction lastInst = firstInst;

    for (Expression arg : funcCall.getArguments()){
      InstPair argIP = arg.accept(this);
      addEdge(lastInst, argIP.getStart());
      lastInst = argIP.getEnd();


      paramVars.add((LocalVar) argIP.getValue());
    }
    Type returnType = ((FuncType) funcCall.getCallee().getType()).getRet();
    CallInst callInst;
    LocalVar resultVar = null;
    if (!(returnType instanceof VoidType)){
      resultVar = mCurrentFunction.getTempVar(returnType);
      callInst = new CallInst(resultVar, funcCall.getCallee(), paramVars);
    } else {
      callInst = new CallInst(funcCall.getCallee(), paramVars);
    }

    addEdge(lastInst, callInst);
    if (resultVar != null) {
      return new InstPair(firstInst, callInst, resultVar);
    } else {
      return new InstPair(firstInst, callInst);
    }

  }
  private InstPair visitShortCircuitOp(OpExpr operation){
    InstPair leftIP = operation.getLeft().accept(this);
    LocalVar resultVar = mCurrentFunction.getTempVar(operation.getType());
    JumpInst jumpInst = new JumpInst((LocalVar) leftIP.getValue());

    InstPair rightIP = operation.getRight().accept(this);
    CopyInst shortCircuitCopy, normalCopy;

    if (operation.getOp()==OpExpr.Operation.LOGIC_OR){
      BooleanConstant trueConst = BooleanConstant.get(mCurrentProgram, true);
      shortCircuitCopy = new CopyInst(resultVar, trueConst);
      normalCopy = new CopyInst(resultVar, (LocalVar) rightIP.getValue());
    } else {
      BooleanConstant falseConst = BooleanConstant.get(mCurrentProgram, false);
      shortCircuitCopy = new CopyInst(resultVar, falseConst);
      normalCopy = new CopyInst(resultVar, (LocalVar) rightIP.getValue());
    }

    NopInst mergeInst = new NopInst();

    addEdge(leftIP.getEnd(), jumpInst);
    if (operation.getOp() == OpExpr.Operation.LOGIC_OR){
      addEdge(jumpInst, rightIP.getStart());
      addJumpEdge(jumpInst, shortCircuitCopy);
    } else {
      addEdge(jumpInst, shortCircuitCopy);
      addJumpEdge(jumpInst, rightIP.getStart());
    }

    addEdge(rightIP.getEnd(), normalCopy);
    addEdge(normalCopy, mergeInst);
    addEdge(shortCircuitCopy, mergeInst);

    return new InstPair(leftIP.getStart(), mergeInst, resultVar);

  }
  /**
   * to Handle Operations like Arithmetics and Comparisons Also to handle logical operations (and,
   * or, not)
   */
  @Override
  public InstPair visit(OpExpr operation) {
    if (operation.getOp() == OpExpr.Operation.LOGIC_AND || operation.getOp() == OpExpr.Operation.LOGIC_OR){
      return visitShortCircuitOp(operation);
    }
    InstPair leftIP = operation.getLeft().accept(this);
    InstPair rightIP =
            operation.getRight() != null ?
                    operation.getRight().accept(this) :
                    new InstPair(new NopInst(), new NopInst());

    LocalVar resultVar = mCurrentFunction.getTempVar(operation.getType());

    Instruction firstInst = leftIP.getStart();

    Instruction opInst = null;
    switch (operation.getOp()){
      case ADD:
        opInst = new BinaryOperator(BinaryOperator.Op.Add, resultVar,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case SUB:
        opInst = new BinaryOperator(BinaryOperator.Op.Sub, resultVar,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case MULT:
        opInst = new BinaryOperator(BinaryOperator.Op.Mul, resultVar,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case DIV:
        opInst = new BinaryOperator(BinaryOperator.Op.Div, resultVar,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case GE:
        opInst = new CompareInst(resultVar, CompareInst.Predicate.GE,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case GT:
        opInst = new CompareInst(resultVar, CompareInst.Predicate.GT,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case LE:
        opInst = new CompareInst(resultVar, CompareInst.Predicate.LE,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case LT:
        opInst = new CompareInst(resultVar, CompareInst.Predicate.LT,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case EQ:
        opInst = new CompareInst(resultVar, CompareInst.Predicate.EQ,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case NE:
        opInst = new CompareInst(resultVar, CompareInst.Predicate.NE,
                (LocalVar) leftIP.getValue(), (LocalVar) rightIP.getValue());
        break;
      case LOGIC_NOT:
        opInst = new UnaryNotInst(resultVar, (LocalVar) leftIP.getValue());
        break;

    }


    if (opInst != null) {
      if (opInst instanceof UnaryNotInst){
        addEdge(leftIP.getEnd(), opInst);
      } else {
        addEdge(leftIP.getEnd(), rightIP.getStart());
        addEdge(rightIP.getEnd(), opInst);
      }
    }

    return new InstPair(firstInst, opInst, resultVar);

  }



  /** "in repo by mistake"; ignore **/
  private InstPair visit(Expression expression) {
    return null;
  }

  /**
   * It should compute the address into the array, do the load, and return the value in a LocalVar.
   */
  @Override
  public InstPair visit(ArrayAccess access) {
    // Assumes arrays are ONLY global //
    Symbol a = access.getBase();
    Type arrayType = a.getType(); // expected to be ArrayType

    InstPair indexIP = access.getIndex().accept(this);
    LocalVar indexValue = (LocalVar) indexIP.getValue();

    Type elementType = ((ArrayType) arrayType).getBase();

    // USE ELEMENT TYPE, NOT ARRAYTYPE. ADDRVAR SHOULD HOLD TYPE OF ELEMENT. BRUH.
    AddressVar addrVar = mCurrentFunction.getTempAddressVar(elementType);

    LocalVar resultVar = mCurrentFunction.getTempVar(elementType);

    // initializes addrVar w/ AddressAt instruction before use
    // so addrVar now has a new value

    AddressAt addressAt = new AddressAt(addrVar, a, indexValue);
//    System.out.println("result var in arrayaccess is: " + resultVar.getType().toString());
    LoadInst loadInst = new LoadInst(resultVar, addrVar);

    addEdge(indexIP.getEnd(), addressAt);
    addEdge(addressAt, loadInst);

    return new InstPair(indexIP.getStart(), loadInst, resultVar);

  }

  /**
   * Copy the literal into a tempVar
   */
  @Override
  public InstPair visit(LiteralBool literalBool) {
    LocalVar dest = mCurrentFunction.getTempVar(literalBool.getType());
    BooleanConstant boolVal = BooleanConstant.get(mCurrentProgram, literalBool.getValue());
    CopyInst copyInst = new CopyInst(dest, boolVal);
//    return new InstPair(copyInst, boolVal);
    return new InstPair(copyInst, dest);
  }

  /**
   * Copy the literal into a tempVar
   */
  @Override
  public InstPair visit(LiteralInt literalInt) {
    LocalVar dest = mCurrentFunction.getTempVar(literalInt.getType());
    IntegerConstant intVal = IntegerConstant.get(mCurrentProgram, literalInt.getValue());
    CopyInst copyInst = new CopyInst(dest, intVal);
//    return new InstPair(copyInst, intVal);
    return new InstPair(copyInst, dest);
  }

  /**
   * Lower a Return.
   */
  @Override
  public InstPair visit(Return ret) {
    InstPair indexIP = ret.getValue().accept(this);
    ReturnInst returnInst = new ReturnInst(((LocalVar) indexIP.getValue()));
    addEdge(indexIP.getEnd(), returnInst);
    return new InstPair(indexIP.getStart(), returnInst);

  }

  /**
   * Break Node
   */
  @Override
  public InstPair visit(Break brk) {
    Instruction loopExit = loopExitStack.get(loopExitStack.size() - 1);
    Instruction loopHead = loopHeadStack.get(loopHeadStack.size() - 1);

    NopInst breakInst = new NopInst();
    addEdge(breakInst, loopExit);

    return new InstPair(breakInst, new NopInst());


  }

  /**
   * Continue Node
   */
  @Override
  public InstPair visit(Continue cnt) {
    Instruction loopHead = loopHeadStack.get(loopHeadStack.size() - 1);
    NopInst continueInst = new NopInst();
    addEdge(continueInst, loopHead);
    return new InstPair(continueInst, continueInst);
  }

  /**
   * Control Structures Make sure to correctly connect the branches and the join block
   */
  @Override
  public InstPair visit(IfElseBranch ifElseBranch) {
    InstPair conditionIP = ifElseBranch.getCondition().accept(this);
    JumpInst jumpInst = new JumpInst((LocalVar) conditionIP.getValue());

    InstPair thenIP = ifElseBranch.getThenBlock().accept(this);
    InstPair elseIP = ifElseBranch.getElseBlock().accept(this);

    NopInst mergeInst = new NopInst();
    addEdge(conditionIP.getEnd(), jumpInst);
    addEdge(jumpInst, elseIP.getStart());
    addJumpEdge(jumpInst, thenIP.getStart());

    addEdge(thenIP.getEnd(), mergeInst);
    addEdge(elseIP.getEnd(), mergeInst);
    return new InstPair(conditionIP.getStart(), mergeInst);
  }

  /**
   * Loop Structures Make sure to correctly connect the loop condition to the body
   */
  @Override
  public InstPair visit(Loop loop) {
    Instruction loopHead = new NopInst();
    Instruction loopExit = new NopInst();

    loopExitStack.add(loopExit);
    loopHeadStack.add(loopHead);

    InstPair bodyIP = loop.getBody().accept(this);


    addEdge(loopHead, bodyIP.getStart());
    addEdge(bodyIP.getEnd(), loopHead);

    loopExitStack.remove(loopExitStack.size() - 1);
    loopHeadStack.remove(loopHeadStack.size() - 1);

    return new InstPair(loopHead, loopExit);

  }
}
