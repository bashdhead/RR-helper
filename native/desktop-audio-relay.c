/* RR desktop audio relay. Loopback TCP -> private PulseAudio UNIX socket.
 * Client authenticates before any PCM is exposed. No microphone/hardware access. */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <errno.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <unistd.h>

static volatile sig_atomic_t stopped;
static volatile sig_atomic_t children;
static void finish(int signal_number){(void)signal_number;stopped=1;}
static void reap(int signal_number){(void)signal_number;while(waitpid(-1,NULL,WNOHANG)>0)if(children>0)--children;}
static int write_all(int fd,const void *data,size_t size){const char *p=data;while(size){ssize_t n=send(fd,p,size,MSG_NOSIGNAL);if(n<=0)return -1;p+=n;size-=n;}return 0;}
static int authorized(int client,const char *token){
    char line[96]={0};size_t n=0;struct timeval timeout={3,0};setsockopt(client,SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof(timeout));
    while(n<sizeof(line)-1){char c;ssize_t got=recv(client,&c,1,0);if(got!=1)return 0;if(c=='\n')break;line[n++]=c;}
    line[n]=0;char expected[96];snprintf(expected,sizeof(expected),"RR-AUDIO1 %s",token);
    size_t wanted=strlen(expected);unsigned mismatch=(unsigned)(n^wanted);for(size_t i=0;i<wanted;i++)mismatch|=(unsigned char)line[i]^(unsigned char)expected[i];
    memset(line,0,sizeof(line));if(mismatch)return 0;timeout.tv_sec=0;setsockopt(client,SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof(timeout));return 1;
}
int main(int argc,char **argv){
    if(argc!=4){fputs("Usage: desktop-audio-relay PORT PRIVATE_UNIX_SOCKET TOKEN_FILE\n",stderr);return 2;}
    char *end=NULL;long port=strtol(argv[1],&end,10);if(!end||*end||port<1024||port>65535||strlen(argv[2])>=sizeof(((struct sockaddr_un*)0)->sun_path))return 2;
    char token[65]={0};FILE *file=fopen(argv[3],"r");if(!file)return 2;if(!fgets(token,sizeof(token),file)){fclose(file);return 2;}fclose(file);token[strcspn(token,"\r\n")]=0;
    size_t length=strlen(token);if(length<8||length>64)return 2;for(size_t i=0;i<length;i++)if(!((token[i]>='a'&&token[i]<='z')||(token[i]>='A'&&token[i]<='Z')||(token[i]>='0'&&token[i]<='9')))return 2;
    struct sigaction handler={0};handler.sa_handler=finish;sigemptyset(&handler.sa_mask);sigaction(SIGTERM,&handler,NULL);sigaction(SIGINT,&handler,NULL);
    handler.sa_handler=reap;handler.sa_flags=SA_RESTART;sigaction(SIGCHLD,&handler,NULL);signal(SIGPIPE,SIG_IGN);
    int server=socket(AF_INET,SOCK_STREAM|SOCK_CLOEXEC,0);if(server<0)return 2;int yes=1;setsockopt(server,SOL_SOCKET,SO_REUSEADDR,&yes,sizeof(yes));
    struct sockaddr_in address={.sin_family=AF_INET,.sin_port=htons((unsigned short)port)};inet_pton(AF_INET,"127.0.0.1",&address.sin_addr);
    if(bind(server,(struct sockaddr*)&address,sizeof(address))||listen(server,4)){perror("audio listen");close(server);return 2;}
    while(!stopped){
        int client=accept4(server,NULL,NULL,SOCK_CLOEXEC);if(client<0){if(errno==EINTR)continue;break;}
        if(children>=3||!authorized(client,token)){write_all(client,"ERR\n",4);close(client);continue;}
        sigset_t blocked,previous;sigemptyset(&blocked);sigaddset(&blocked,SIGCHLD);sigprocmask(SIG_BLOCK,&blocked,&previous);
        pid_t child=fork();if(child<0){sigprocmask(SIG_SETMASK,&previous,NULL);close(client);continue;}
        if(child==0){sigprocmask(SIG_SETMASK,&previous,NULL);
            close(server);signal(SIGTERM,SIG_DFL);signal(SIGINT,SIG_DFL);signal(SIGCHLD,SIG_DFL);
            int source=socket(AF_UNIX,SOCK_STREAM|SOCK_CLOEXEC,0);struct sockaddr_un local={.sun_family=AF_UNIX};strncpy(local.sun_path,argv[2],sizeof(local.sun_path)-1);
            if(source<0||connect(source,(struct sockaddr*)&local,sizeof(local))){write_all(client,"ERR\n",4);_exit(2);}
            if(write_all(client,"OK PCM16LE 48000 2\n",sizeof("OK PCM16LE 48000 2\n")-1))_exit(0);
            char buffer[7680];ssize_t n;while((n=read(source,buffer,sizeof(buffer)))>0)if(write_all(client,buffer,(size_t)n))break;
            close(source);close(client);_exit(0);
        }
        ++children;sigprocmask(SIG_SETMASK,&previous,NULL);close(client);
    }
    close(server);memset(token,0,sizeof(token));return 0;
}
