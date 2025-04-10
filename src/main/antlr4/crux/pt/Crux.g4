grammar Crux;
program: declList EOF;

declList: decl*;

decl
 : varDecl | arrayDecl | funcDefn;

varDecl: Var Identifier type ';';

type: Identifier;

literal: Integer | True | False;

designator : Identifier (OPEN_BRACKET expr0 CLOSE_BRACKET)?;

expr0 : expr1 (op0 expr1)?;
expr1 : expr2 | expr1 op1 expr2;
expr2 : expr3 | expr2 op2 expr3;
expr3 :
    '!' expr3 | OPEN_PAREN expr0 CLOSE_PAREN |
    designator | callExpr | literal;

callExpr : Identifier OPEN_PAREN exprList CLOSE_PAREN;
exprList : (expr0 (COMMA expr0)* )?;

param : Identifier type;
paramList : (param (COMMA param)*)?;

arrayDecl :
    Var Identifier OPEN_BRACKET Integer
    CLOSE_BRACKET type SEMICOLON;
funcDefn:
    FUNC Identifier OPEN_PAREN paramList CLOSE_PAREN
    (type)? stmtBlock;

stmtBlock : OPEN_BRACE stmtList CLOSE_BRACE;
stmtList : stmt*;
stmt :
    varDecl | callStmt | assignStmt | ifStmt | loopStmt |
    breakStmt | continueStmt | returnStmt;

returnStmt : RETURN expr0 SEMICOLON;
continueStmt : CONTINUE SEMICOLON;
breakStmt : BREAK SEMICOLON;
loopStmt : LOOP stmtBlock;
ifStmt : IF expr0 stmtBlock (ELSE stmtBlock)?;
callStmt : callExpr SEMICOLON;
assignStmt: designator ASSIGN expr0 SEMICOLON;

op0 :
    GREATER_EQUAL | LESS_EQUAL |
    NOT_EQUAL | EQUAL |
    GREATER_THAN | LESS_THAN;

op1 :
    ADD | SUB | OR;

op2 :
    MUL | DIV | AND;


Var: 'var';

OPEN_PAREN : '(';
CLOSE_PAREN : ')';
OPEN_BRACE : '{';
CLOSE_BRACE : '}';
OPEN_BRACKET : '[';
CLOSE_BRACKET : ']';
ASSIGN : '=';
COMMA : ',';
COLON : ':';
SEMICOLON : ';';


FUNC : 'func';
RETURN : 'return';
BREAK : 'break';
CONTINUE : 'continue';
LOOP : 'loop';
IF : 'if';
ELSE : 'else';

GREATER_EQUAL : '>=';
LESS_EQUAL : '<=';
NOT_EQUAL : '!=';
EQUAL : '==';
GREATER_THAN : '>';
LESS_THAN : '<';

ADD : '+'; SUB : '-'; OR : '||';
MUL : '*'; DIV : '/'; AND : '&&';

True : 'true';
False : 'false';

Integer
 : '0'
 | [1-9] [0-9]*
 ;

Identifier
 : [a-zA-Z] [a-zA-Z0-9_]*
 ;


WhiteSpaces
 : [ \t\r\n]+ -> skip
 ;

Comment
 : '//' ~[\r\n]* -> skip
 ;
