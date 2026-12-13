# Job Scheduler creation in SD

### Build a general-purpose distributed job scheduler framework in Go.
#### Tasks:
    - [x] Create a API gateway
    - [] Create Load balancer for the application
    - [] Create Scheduler service
    - [] Create Executor service

#### Task_1 / Problem_1
1. Initial idea is to create a API gateway from scratch,  
 but for the initial stage lets try to go with some open source tools for it and test out its working and efectiveness.  
 The following are the possible suggestions taken into:  
    * Tyk
    * Apache APISIX
    * KrakenD

#### Problem_2
1. **What do i need to do from here 😭.**  How a user when he (for now lets assume we connect to localhost) he connects to the application, what he should connect to it...  
##### Ideas:  
    1. Write a custom chi router with middleware to navigate he request to KrakenD API gateway where i define the load balancing configuration, end points, url mapping with HTTP request types allowed.
    2. Is there a way I am missing where I dont chi router and directly connect to API gateway and connect to application.  

##### Current implmentation:  
    1. Create a chi router.
    2. Create a server to connect the users by using reverse proxy.
    3. Redirect the requests to the API Gateway.
    4. Here the request from API gateway to handle request to load balancer.

###### Current blocker and how it is solved:
1. The current blocker is when defining the **backend** endpoint to connect to application which is defined as previously like 
```
"host": ["http://localhost:3000"]
```
2. The issue is when hitting the endpoint **http://localhost:8080/v1/test** is returns status 500
3. This is due to docker container use the _i.p: 172.18.0.1_ , this for communication with in docker network
4. This is overcomed by defining
```
extra_host:  
```
inside service properties and redifining the backend endpoint as   
```
"host": ["http://host.docker.internal:3000"]
```

**NOTE** : When the application is also containeized we can avoid this approach. 

#### Task_2 / Problem_2  [Hold for time being]
1. Now need a load balancer for the application.  
The basic open source idea to use is:  
    * HAProxy
    * NGINX

##### Current plan:
1. Add docker compose service for HAproxy 
2. Understand and add config properties for HAproxy
3. Try to see various posibility for reverse proxy, blocking other incomming request other that from API gateway and configure outgoing request to accept from load balancer to application. 

#### Task 3:
1. Initial idea is to create a API for the applications for GET, POST, PUT, DELETE.
2. Add the logic for scheduler.
3. Add the logic for Worker service.

#### Task_1 / Problem_1
1. What is the architecute for the current application, need a HRD diagram to follow it.

##### Current Idea:
1. Instead of looking for the best DB, suitable type, ... We will be following the current plan mentioned in [Ref_Document](Distributed job scheduler_ open-source architecture and LLD.md) so lets build it and then optimise it.
