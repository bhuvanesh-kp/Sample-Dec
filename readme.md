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
