package crux.ast.types;

import crux.ast.SymbolTable.Symbol;
import crux.ast.*;
import crux.ast.traversal.NullNodeVisitor;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * This class will associate types with the AST nodes from Stage 2
 */
public final class TypeChecker {
  private final ArrayList<String> errors = new ArrayList<>();

  public ArrayList<String> getErrors() {
    return errors;
  }

  public void check(DeclList ast) {
    var inferenceVisitor = new TypeInferenceVisitor();
    inferenceVisitor.visit(ast);
  }

  /**
   * Helper function, should be used to add error into the errors array
   */
  private void addTypeError(Node n, String message) {
    errors.add(String.format("TypeError%s[%s]", n.getPosition(), message));
  }

  /**
   * Helper function, should be used to record Types if the Type is an ErrorType then it will call
   * addTypeError
   */
  private void setNodeType(Node n, Type ty) {
    ((BaseNode) n).setType(ty);
    if (ty.getClass() == ErrorType.class) {
      var error = (ErrorType) ty;
      addTypeError(n, error.getMessage());
    }
  }

  /**
   * Helper to retrieve Type from the map
   */
  public Type getType(Node n) {
    return ((BaseNode) n).getType();
  }


  /**
   * This calls will visit each AST node and try to resolve it's type with the help of the
   * symbolTable.
   */
  private final class TypeInferenceVisitor extends NullNodeVisitor<Void> {
    private Symbol currentFunctionSymbol;
    private Type currentFunctionReturnType;

    private boolean hasBreak;
    private boolean lastStatementReturns;

    @Override
    public Void visit(VarAccess vaccess) {
      Symbol symbol = vaccess.getSymbol();
      Type type = symbol.getType();
      setNodeType(vaccess, type);
      return null;
    }

    @Override
    public Void visit(ArrayDecl arrayDecl) {
      Symbol symbol = arrayDecl.getSymbol();
      Type type = symbol.getType();
      if (!(type instanceof ArrayType)){
        setNodeType(arrayDecl, new ErrorType("Declared Array Not ArrayType."));
      }

      Type baseType = ((ArrayType) type).getBase();
      if (!(baseType instanceof IntType) && !(baseType instanceof BoolType)) {
        setNodeType(arrayDecl, new ErrorType("Invalid base type for array: " + baseType));
        return null;
      }

      setNodeType(arrayDecl, type);
      lastStatementReturns = false;
      return null;
    }

    @Override
    public Void visit(Assignment assignment) {
      Type loc = inferType(assignment.getLocation());
      Type val = inferType(assignment.getValue());

      setNodeType(assignment, loc.assign(val));
      lastStatementReturns = false;
      return null;
    }

    @Override
    public Void visit(Break brk) {
      hasBreak = true;
      lastStatementReturns = false;
      return null;
    }

    @Override
    public Void visit(FuncCall funcCall) {
      // Visits all argument expressions and implicitly sets types
      for (Expression arg : funcCall.getArguments()){
        arg.accept(this);
      }

      Symbol callee = funcCall.getCallee();

      // Cannot declare as FuncType since .getType() returns base type
      Type calleeType = callee.getType();

      // Ensures type is FuncType
      if (!(calleeType instanceof FuncType)){
        setNodeType(funcCall, new ErrorType("Callee is not a function: " + callee.getName()));
        return null;
      }

      FuncType funcType = (FuncType) calleeType;
      TypeList actualArgTypes = new TypeList();

      for (Expression arg : funcCall.getArguments()){
        actualArgTypes.append(getType(arg));
      }

      Type result = funcType.call(actualArgTypes);
      setNodeType(funcCall, result);
      lastStatementReturns = false;
      return null;

    }

    @Override
    public Void visit(Continue cont) {
      return null;
    }

    @Override
    public Void visit(DeclList declList) {
      for (Node n : declList.getChildren()){
        n.accept(this);
      }
      return null;
    }

    @Override
    public Void visit(FuncDef funcDef) {
      lastStatementReturns = false;
      currentFunctionSymbol = funcDef.getSymbol();
      Type funcType = currentFunctionSymbol.getType();
      if (!(funcType instanceof FuncType)){
        setNodeType(funcDef, new ErrorType("Declared type of function is not FuncType."));
        return null;
      }

      FuncType ft = ((FuncType) funcType);
      currentFunctionReturnType = ft.getRet();

      // If function is main, check return type and params
      if (currentFunctionSymbol.getName().equals("main")){
        if (!funcDef.getParameters().isEmpty()){
          addTypeError(funcDef, "main() must have no parameters.");
          return null;
        }
        if (!(currentFunctionReturnType instanceof VoidType)){
          addTypeError(funcDef, "main() must return void.");
          return null;
        }
      }

      // Verify all arguments are Int or Bool
      List<Symbol> parameters = funcDef.getParameters();
      for (Symbol s : parameters){
        Type type = s.getType();
        if (!(type instanceof IntType) && !(type instanceof BoolType)){
          addTypeError(funcDef, "Invalid parameter types: " + type);
        }
      }


      funcDef.getStatements().accept(this);

      // Check whether return type matches
      if (!(currentFunctionReturnType instanceof VoidType) && (!lastStatementReturns)){
          addTypeError(funcDef, "Requires return statement");
      }

      setNodeType(funcDef, funcType);
      return null;
    }

    @Override
    public Void visit(IfElseBranch ifElseBranch) {
      ifElseBranch.getCondition().accept(this);
      Type conditionType = getType(ifElseBranch.getCondition());
      if (!(conditionType instanceof BoolType)){
        setNodeType(ifElseBranch, new ErrorType("Condition is not boolean; it is: " + conditionType));
      }

      boolean previousReturn = lastStatementReturns;
      lastStatementReturns = false;
      ifElseBranch.getThenBlock().accept(this);
      boolean thenReturns = lastStatementReturns;

      lastStatementReturns = false;
      ifElseBranch.getElseBlock().accept(this);
      boolean elseReturns = lastStatementReturns;

      lastStatementReturns = thenReturns && elseReturns;
      return null;
    }

    @Override
    public Void visit(ArrayAccess access) {
      access.getIndex().accept(this);

      Type indexType = getType(access.getIndex());
      Symbol arraySymbol = access.getBase();
      Type baseType = arraySymbol.getType();

      if (!(baseType instanceof ArrayType)) {
        setNodeType(access, new ErrorType("Base symbol is not an array: " + arraySymbol.getName()));
        return null;
      }

      ArrayType arrayType = (ArrayType) baseType;
      Type resultType = arrayType.index(indexType);
      setNodeType(access, resultType);
      return null;

    }

    @Override
    public Void visit(LiteralBool literalBool) {
      setNodeType(literalBool, new BoolType());
      return null;
    }

    @Override
    public Void visit(LiteralInt literalInt) {
      setNodeType(literalInt, new IntType());
      return null;
    }

    @Override
    public Void visit(Loop loop) {
      hasBreak = false;
      loop.getBody().accept(this);
      return null;
    }

    @Override
    public Void visit(OpExpr op) {
      op.getLeft().accept(this);
      if (op.getOp() != OpExpr.Operation.LOGIC_NOT){
        op.getRight().accept(this);
      }

      Type left = getType(op.getLeft());
      Type right = (op.getOp() != OpExpr.Operation.LOGIC_NOT)
              ? getType(op.getRight())
              : null;

      Type resultType;

      switch (op.getOp()){
        case GT:
        case GE:
        case LT:
        case LE:
        case NE:
        case EQ:
          resultType = left.compare(right);
          break;
        case ADD:
          resultType = left.add(right);
          break;
        case SUB:
          resultType = left.sub(right);
          break;
        case MULT:
          resultType = left.mul(right);
          break;
        case DIV:
          resultType = left.div(right);
          break;
        case LOGIC_AND:
          resultType = left.and(right);
          break;
        case LOGIC_OR:
          resultType = left.or(right);
          break;
        case LOGIC_NOT:
          resultType = left.not();
          break;
        default:
          resultType = new ErrorType("Unknown Operator...");
      }
      setNodeType(op, resultType);
      return null;
    }

    @Override
    public Void visit(Return ret) {
      ret.getValue().accept(this);
      Type returnExprType = getType(ret.getValue());
      if (!(returnExprType.equivalent(currentFunctionReturnType))){
        addTypeError(ret, "Return type mismatch: expected " + currentFunctionReturnType + ", but got " + returnExprType);
      }
      setNodeType(ret, returnExprType);
      lastStatementReturns = true;
      return null;
    }

    @Override
    public Void visit(StatementList statementList) {
      lastStatementReturns = false;
      for (Node n : (statementList.getChildren())){
        n.accept(this);
      }
      return null;
    }

    @Override
    public Void visit(VarDecl varDecl) {
      Symbol symbol = varDecl.getSymbol();
      Type declaredType = symbol.getType();
      if (!(declaredType instanceof IntType ) && !(declaredType instanceof BoolType)){
        setNodeType(varDecl, new ErrorType("Declared Array Not ArrayType."));
      }
      setNodeType(varDecl, declaredType);
      lastStatementReturns = false;

      return null;
    }

    private Type inferType(Node node) {
      node.accept(this);
      return ((BaseNode) node).getType();
    }
  }
}
